#!/system/bin/sh
# Prepare /odm payload permissions, SELinux labels, and dynamic HW / OpenGate configs
# before the metamodule (NoMount / Hybrid Mount / OverlayFS) mounts or redirects system/odm.
MODDIR=${0%/*}
LOG=$MODDIR/bind.log
set -u

NM_BIN=/data/adb/modules/nomount/bin/nm
for CANDIDATE in /data/adb/modules/nomount/bin/nm /data/adb/ksu/bin/nm /data/adb/ap/bin/nm; do
    if [ -x "$CANDIDATE" ]; then
        NM_BIN=$CANDIDATE
        break
    fi
done

ODM_ROOT=$MODDIR/odm
if [ ! -d "$ODM_ROOT" ] || [ -L "$ODM_ROOT" ]; then
    ODM_ROOT=$MODDIR/system/odm
fi

log() {
    echo "$1" >> "$LOG"
}

: > "$LOG"
log "begin"

# Release any legacy bind/overlay mounts from this module under /odm/ (e.g. hot update / soft reboot).
for TARGET in $(awk -v root="${MODDIR#/data}/" -v full="$MODDIR/" '
    index($5, "/odm/") == 1 {
        hit = (index($4, root) == 1 || index($4, full) == 1)
        if (!hit) {
            for (i = 7; i <= NF; i++) {
                if ($i == "-") {
                    if ($(i + 2) == "ricoh_pop_x9u") hit = 1
                    break
                }
            }
        }
        if (hit) print $1, $5
    }
' /proc/self/mountinfo | sort -rn | cut -d ' ' -f 2); do
    log "release $TARGET"
    umount -l "$TARGET" >> "$LOG" 2>&1 || exit 1
done

rm -rf "$MODDIR/merged/meishe_lut" "$MODDIR/merged/meishe_lut.next"
mkdir -p "$MODDIR/merged"

HWCFG=/odm/etc/camera/CameraHWConfiguration.config
HWOUT=$ODM_ROOT/etc/camera/CameraHWConfiguration.config
OGDIR=$MODDIR/payload/og
UILAYER=/odm/lib64/camera.oemlayer.uilayer.so
UIOUT=$ODM_ROOT/lib64/camera.oemlayer.uilayer.so

# On soft reboot under NoMount, drop dynamic rules first so $HWCFG reads the stock ROM file.
if [ -x "$NM_BIN" ] && "$NM_BIN" version >/dev/null 2>&1; then
    "$NM_BIN" rule del "$HWCFG" >> "$LOG" 2>&1 || true
    "$NM_BIN" rule del "$UILAYER" >> "$LOG" 2>&1 || true
fi

if [ -f "$MODDIR/disable" ] || [ -f "$MODDIR/remove" ] || [ -f "$MODDIR/skip_mount" ]; then
    rm -f "$HWOUT" "$UIOUT" "$MODDIR/merged/og_ready"
    log "module disabled or skip_mount"
    exit 0
fi

# Cache clean stock copies on cold boot (before metamount.sh overlays /odm), so soft reboots and
# post-mount rollbacks still have the unmodified ROM files.
HWSTOCK=$MODDIR/merged/CameraHWConfiguration.stock
UISTOCK=$MODDIR/merged/camera.oemlayer.uilayer.stock
OVERLAID=$(awk '
    $5 == "/odm" || $5 == "/odm/etc" || $5 == "/odm/etc/camera" || $5 == "/odm/etc/camera/CameraHWConfiguration.config" {
        for (i = 7; i <= NF; i++) {
            if ($i == "-") {
                if ($(i + 1) == "overlay" || $(i + 1) == "tmpfs" || $(i + 2) == "KSU" || $(i + 2) == "APatch" || $(i + 2) == "magisk" || index($4, "/adb/modules/") > 0 || index($(i + 2), "/loop") > 0) {
                    print 1
                }
                break
            }
        }
    }
' /proc/self/mountinfo)
if [ -z "$OVERLAID" ] && [ -f "$HWCFG" ] &&
   { [ ! -f "$HWOUT" ] || ! cmp -s "$HWCFG" "$HWOUT"; } &&
   ! grep -q '0x800040' "$HWCFG" && ! grep -q '3:2          oplus rear photo' "$HWCFG"; then
    cp -f "$HWCFG" "$HWSTOCK"
fi
LIB_OVERLAID=$(awk '
    $5 == "/odm" || $5 == "/odm/lib64" || $5 == "/odm/lib64/camera.oemlayer.uilayer.so" {
        for (i = 7; i <= NF; i++) {
            if ($i == "-") {
                if ($(i + 1) == "overlay" || $(i + 1) == "tmpfs" || $(i + 2) == "KSU" || $(i + 2) == "APatch" || $(i + 2) == "magisk" || $(i + 2) == "ricoh_pop_x9u" || index($4, "/adb/modules/") > 0 || index($(i + 2), "/loop") > 0) {
                    print 1
                }
                break
            }
        }
    }
' /proc/self/mountinfo)
if [ -z "$LIB_OVERLAID" ]; then
    if [ -f "$UILAYER" ] &&
       { [ ! -f "$OGDIR/camera.oemlayer.uilayer.so" ] || ! cmp -s "$UILAYER" "$OGDIR/camera.oemlayer.uilayer.so"; }; then
        cp -f "$UILAYER" "$UISTOCK"
        chown root:root "$UISTOCK"
        chmod 0644 "$UISTOCK"
        chcon u:object_r:vendor_file:s0 "$UISTOCK" 2>>"$LOG" || true
    fi
fi
HWBASE=$HWSTOCK
[ -f "$HWBASE" ] || HWBASE=$HWCFG
HWSRC=$HWBASE

# Pro video ISZ (2x main, 6x tele; O-Log2 too): stock sets the ISO gate of rows 25-40 to 0/0,
# which DoIzoomStable() can never pass; -1 means "no ISO check", like the normal video rows.
# Patched from the live file on every boot. Touch $MODDIR/disable_pro_video_isz to skip.
HWISZ=$MODDIR/merged/CameraHWConfiguration.isz
if [ -f "$MODDIR/disable_pro_video_isz" ]; then
    log "pro video isz disabled"
elif [ -f "$HWBASE" ]; then
    awk -F';' -v OFS=';' '
        /^\[/ { section = $0 }
        section == "[InsensorZoom]" && match($0, /^[ \t]*iZoomSettins\[[0-9]+\]/) {
            row = $0; sub(/^[ \t]*iZoomSettins\[/, "", row); sub(/\].*/, "", row)
            if (row + 0 >= 25 && row + 0 <= 40 && NF == 14 && $12 + 0 == 0 && $13 + 0 == 0 && $12 ~ /^[ \t]*0[ \t]*$/ && $13 ~ /^[ \t]*0[ \t]*$/) {
                $12 = "     -1"; $13 = "     -1"; patched++
            }
        }
        { print }
        END { print patched + 0 > "/dev/stderr" }
    ' "$HWBASE" > "$HWISZ" 2> "$MODDIR/merged/isz_count"
    COUNT=$(cat "$MODDIR/merged/isz_count" 2>/dev/null)
    if [ "$COUNT" = "16" ]; then
        HWSRC=$HWISZ
        log "pro video isz staged (16 rows)"
    else
        log "pro video isz skipped, patched rows=$COUNT (expected 16)"
    fi
fi
# 3:2 photo ratio: the HAL lists no 1.5 photo size, so every lens gets one (payload/ratio32/ratio32.awk).
# Touch $MODDIR/disable_ratio32 to skip.
HWR32=$MODDIR/merged/CameraHWConfiguration.r32
if [ -f "$MODDIR/disable_ratio32" ]; then
    log "ratio32 disabled"
elif [ -f "$HWSRC" ] && ! grep -q '3:2          oplus rear photo' "$HWSRC"; then
    awk -f "$MODDIR/payload/ratio32/ratio32.awk" "$HWSRC" > "$HWR32" 2> "$MODDIR/merged/r32_count"
    if [ "$(cat "$MODDIR/merged/r32_count" 2>/dev/null)" = "8 8 6" ]; then
        HWSRC=$HWR32
    else
        log "ratio32 skipped, sections/rows/raw=$(cat "$MODDIR/merged/r32_count" 2>/dev/null) (expected 8 8 6)"
    fi
else
    log "ratio32 skipped, base config missing or already has it"
fi
# OpenGate (ultra wide, main, 3x): private sensor-mode keys of the patched UI layer -> full-frame
# mode of each lens (og/hw_rows.txt) and SHDR for the physical single-camera sessions
# (og/shdr_rows.txt).
# The UI layer is staged into system/odm/lib64 only when og_ready is set, so no key is left without a row.
# Touch $MODDIR/disable_opengate to skip.
HWOG=$MODDIR/merged/CameraHWConfiguration.og
rm -f "$MODDIR/merged/og_ready"
if [ -f "$MODDIR/disable_opengate" ]; then
    log "opengate disabled"
elif [ -f "$HWSRC" ] && ! grep -q '0x800040' "$HWSRC"; then
    awk -v rows="$OGDIR/hw_rows.txt" -v shdr="$OGDIR/shdr_rows.txt" '
        function emit(f,   l) { while ((getline l < f) > 0) print l; close(f) }
        /^\[/ {
            if (section == "[SHDRTypeMatching]" && !s) { emit(shdr); s = 1 }
            section = $0
        }
        section == "[SHDRTypeMatching]" && !s && /^[ \t]*$/ && last ~ /Mode\[/ { emit(shdr); s = 1 }
        { print; last = $0 }
        !r && /^\[OemCamSeamlessSettingMap\]/ { emit(rows); r = 1 }
        END { print r + 0, s + 0 > "/dev/stderr" }
    ' "$HWSRC" > "$HWOG" 2> "$MODDIR/merged/og_count"
    OGROWS=$(grep -cE '^ *lighthouse[a-z]+\[0x80[02][02](40|00|02)\]\[-1\] = [0-9]+;' "$HWOG")
    SHROWS=$(grep -cE '^ *Mode\[5[2-4]\] += +[023]; +0x800B; +0x000[148];.*#OpenGate' "$HWOG")
    if [ "$(cat "$MODDIR/merged/og_count" 2>/dev/null)" = "1 1" ] && [ "$OGROWS" = "12" ] && [ "$SHROWS" = "3" ]; then
        HWSRC=$HWOG
        : > "$MODDIR/merged/og_ready"
        log "opengate staged (rows=$OGROWS shdr=$SHROWS)"
    else
        log "opengate rows skipped, sections=$(cat "$MODDIR/merged/og_count" 2>/dev/null) rows=$OGROWS shdr=$SHROWS"
    fi
else
    log "opengate rows skipped, base config missing or already has them"
fi

if [ "$HWSRC" != "$HWBASE" ]; then
    mkdir -p "$ODM_ROOT/etc/camera"
    cp -f "$HWSRC" "$HWOUT"
else
    rm -f "$HWOUT"
fi
rm -f "$HWISZ" "$HWR32" "$HWOG"

if [ -f "$MODDIR/merged/og_ready" ] && [ -f "$OGDIR/camera.oemlayer.uilayer.so" ]; then
    mkdir -p "$ODM_ROOT/lib64"
    cp -f "$OGDIR/camera.oemlayer.uilayer.so" "$UIOUT"
else
    rm -f "$UIOUT"
fi

# Label the entire /odm module tree before metamount.sh runs:
#   - /odm/etc/**                        -> vendor_configs_file
#   - /odm/lib64/camera/*.bin            -> vendor_file
#   - /odm/lib64/camera.oemlayer.uilayer -> vendor_file (loaded by camera HAL)
#   - /odm/lib64/lib*.so                 -> same_process_hal_file (loaded by camera & gallery apps)
if [ -d "$ODM_ROOT" ]; then
    chown -R root:root "$ODM_ROOT"
    find -H "$ODM_ROOT" -type d -exec chmod 0755 {} +
    find -H "$ODM_ROOT" -type f -exec chmod 0644 {} +
    chcon u:object_r:vendor_file:s0 "$ODM_ROOT" 2>>"$LOG" || true
    if [ -L "$MODDIR/system/odm" ]; then
        chcon -h u:object_r:vendor_file:s0 "$MODDIR/system/odm" 2>>"$LOG" || true
    fi
    if [ -d "$ODM_ROOT/etc" ]; then
        find -H "$ODM_ROOT/etc" -exec chcon u:object_r:vendor_configs_file:s0 {} + 2>>"$LOG" || true
    fi
    if [ -d "$ODM_ROOT/lib64" ]; then
        find -H "$ODM_ROOT/lib64" -exec chcon u:object_r:vendor_file:s0 {} + 2>>"$LOG" || true
        for LIB in "$ODM_ROOT/lib64"/lib*.so; do
            [ -f "$LIB" ] || continue
            chcon u:object_r:same_process_hal_file:s0 "$LIB" 2>>"$LOG" || true
        done
    fi
fi

log "post-fs-data end"
