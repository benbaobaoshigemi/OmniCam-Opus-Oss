#!/system/bin/sh
# Verify metamodule /odm injection (NoMount / Hybrid Mount / OverlayFS) without redundant bind mounts,
# and fall back per subtree only when a metamodule missed files or failed to preserve SELinux labels.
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

has_label() {
    ls -dZ "$1" 2>/dev/null | grep -q ":$2:"
}

if [ -f "$MODDIR/disable" ] || [ -f "$MODDIR/remove" ] || [ -f "$MODDIR/skip_mount" ]; then
    log "post-mount skipped (disabled or skip_mount)"
    exit 0
fi

# Hybrid Mount / OverlayFS metamodules register each mount they create in KernelSU's umount list,
# and KernelSU unmounts the list for every app whose profile does not turn that off; the profile is
# set only in the manager and KernelSU drops it when the app is reset. Camera and gallery both need
# these /odm files, so any module mountpoint under /odm is removed from the list. Under VFS
# redirectors (NoMount) there are no /odm module entries in mountinfo, so this is a no-op.
remove_odm_umounts() {
    KSUD=/data/adb/ksud
    [ -x "$KSUD" ] || KSUD=/data/adb/ksu/bin/ksud
    [ -x "$KSUD" ] || return 0
    for MNT in $(awk '
        $5 == "/odm" || index($5, "/odm/") == 1 {
            for (i = 7; i <= NF; i++) {
                if ($i == "-") {
                    if ($(i + 1) == "overlay" || $(i + 1) == "tmpfs" || $(i + 2) == "KSU" || $(i + 2) == "APatch" || $(i + 2) == "magisk" || $(i + 2) == "ricoh_pop_x9u" || index($4, "/adb/modules/") > 0 || index($(i + 2), "/loop") > 0) {
                        print $5
                    }
                    break
                }
            }
        }
    ' /proc/self/mountinfo | sort -u); do
        "$KSUD" umount remove "$MNT" > /dev/null 2>&1 || true
    done
}

is_nomount_active() {
    [ ! -f "$MODDIR/skip_mount" ] || return 1
    [ -x "$NM_BIN" ] || return 1
    [ ! -f /data/adb/modules/nomount/disable ] || return 1
    [ ! -f /data/adb/modules/nomount/remove ] || return 1
    [ ! -f /data/adb/nomount/disable ] || return 1
    if [ -L /data/adb/metamodule ] || [ -e /data/adb/metamodule ]; then
        [ "$(readlink -f /data/adb/metamodule 2>/dev/null)" = "/data/adb/modules/nomount" ] || return 1
    fi
    "$NM_BIN" version >/dev/null 2>&1
}

bind_file() {
    SOURCE="$1"
    TARGET="$2"
    LABEL=${3:-u:object_r:vendor_configs_file:s0}
    TYPE=${LABEL#*:}; TYPE=${TYPE#*:}; TYPE=${TYPE%%:*}
    if [ ! -f "$SOURCE" ] || [ ! -f "$TARGET" ]; then
        log "file bind skip $TARGET"
        return 1
    fi
    chown root:root "$SOURCE"
    chmod 0644 "$SOURCE"
    chcon "$LABEL" "$SOURCE" 2>>"$LOG" || true
    if ! has_label "$SOURCE" "$TYPE"; then
        log "file label FAIL $SOURCE ($TYPE)"
        return 1
    fi
    if mount --bind "$SOURCE" "$TARGET" >> "$LOG" 2>&1; then
        if has_label "$TARGET" "$TYPE"; then
            log "file bind ok $TARGET"
            return 0
        fi
        umount -l "$TARGET" >> "$LOG" 2>&1 || true
        log "file target label FAIL $TARGET ($TYPE)"
        return 1
    fi
    log "file bind FAIL $TARGET"
    return 1
}

ensure_payload_file() (
    source=$1 target=$2 label=$3
    type=${label#*:}; type=${type%%:*}
    if cmp -s "$source" "$target" && has_label "$target" "$type"; then
        return 0
    fi
    bind_file "$source" "$target" "$label" &&
        cmp -s "$source" "$target" && has_label "$target" "$type"
)

restore_stock_file() {
    TARGET=$1
    STOCK_COPY=$2
    MOD_COPY=$3
    LABEL=$4
    TYPE=${LABEL#*:}; TYPE=${TYPE#*:}; TYPE=${TYPE%%:*}
    if is_nomount_active; then
        "$NM_BIN" rule del "$TARGET" >> "$LOG" 2>&1 || true
    fi
    if [ -f "$TARGET" ] && has_label "$TARGET" "$TYPE" &&
       { [ ! -f "$MOD_COPY" ] || ! cmp -s "$MOD_COPY" "$TARGET"; }; then
        return 0
    fi
    if [ -f "$STOCK_COPY" ] && bind_file "$STOCK_COPY" "$TARGET" "$LABEL"; then
        return 0
    fi
    return 1
}

label_tree() {
    DIR=$1
    chown -R root:root "$DIR"
    find "$DIR" -type d -exec chmod 0755 {} +
    find "$DIR" -type f -exec chmod 0644 {} +
    find "$DIR" -exec chcon u:object_r:vendor_configs_file:s0 {} + 2>>"$LOG" || true
}

lookup_payload_matches() (
    expected=$1 live=$2
    [ -d "$expected" ] && [ -d "$live" ] || exit 1
    has_label "$live" vendor_configs_file || exit 1
    for source in "$expected"/*; do
        [ -f "$source" ] || continue
        leaf=${source##*/}
        cmp -s "$source" "$live/$leaf" && has_label "$live/$leaf" vendor_configs_file || exit 1
    done
)

ensure_merged_lookup_payload() (
    live=$1 extra=$2 dest=$3
    lookup_payload_matches "$extra" "$live" && exit 0
    [ -d "$live" ] && [ -d "$extra" ] || exit 1

    # Stage away from any visible mount. A failed staging/mount leaves the previous tree intact.
    next="$dest.next"
    mkdir "$next" || exit 1
    if ! (cp -a "$live"/. "$next"/ && cp -a "$extra"/. "$next"/ &&
            label_tree "$next" && lookup_payload_matches "$extra" "$next"); then
        rm -rf "$next" # staging directory created above, never the live mount
        exit 1
    fi
    if ! mount --bind "$next" "$live" >> "$LOG" 2>&1; then
        rm -rf "$next"
        exit 1
    fi
    lookup_payload_matches "$extra" "$live"
)

HWCFG=/odm/etc/camera/CameraHWConfiguration.config
HWOUT=$ODM_ROOT/etc/camera/CameraHWConfiguration.config
UILAYER=/odm/lib64/camera.oemlayer.uilayer.so
UIOUT=$ODM_ROOT/lib64/camera.oemlayer.uilayer.so

# Safety net if dynamic HW config was written after nm module load (UI layer waits until HW config is verified below).
if is_nomount_active && [ -f "$HWOUT" ] && ! cmp -s "$HWOUT" "$HWCFG"; then
    "$NM_BIN" rule add "$HWCFG" "$HWOUT" >> "$LOG" 2>&1 || true
fi

required_payload_failures=0
record_payload_failure() {
    required_payload_failures=$((required_payload_failures + 1))
    log "payload not ready: $1"
}

# Reconcile independent files even when only one disagrees. Do not rebind matching files.
for name in camera_unit_config camera_unit_feature_config.protobuf oplus_camera_config oplus_camera_algo_switch_config oplus_camera_aps_config oplus_camera_preview_decision_config.json; do
    ensure_payload_file "$ODM_ROOT/etc/camera/config/$name" "/odm/etc/camera/config/$name" u:object_r:vendor_configs_file:s0 ||
        record_payload_failure "camera configuration: $name"
done
ensure_payload_file "$ODM_ROOT/etc/audio/audio_policy_volumes.xml" /odm/etc/audio/audio_policy_volumes.xml u:object_r:vendor_configs_file:s0 ||
    record_payload_failure "audio policy"
ensure_merged_lookup_payload /odm/etc/camera/meishe_lut "$ODM_ROOT/etc/camera/meishe_lut" "$MODDIR/merged/meishe_lut" ||
    record_payload_failure "Meishe lookup assets"
for name in gamma_preview_sdr_conf.json gamma_quick_sdr_conf.json gamma_preview_hdr_conf.json; do
    ensure_payload_file "$ODM_ROOT/etc/camera/$name" "/odm/etc/camera/$name" u:object_r:vendor_configs_file:s0 ||
        record_payload_failure "preview transfer: $name"
done

# Dynamic CameraHWConfiguration.config: checked independently so install-time image or partial metamodules still get it.
if [ -f "$HWOUT" ]; then
    ensure_payload_file "$HWOUT" "$HWCFG" u:object_r:vendor_configs_file:s0 ||
        record_payload_failure "generated camera hardware configuration"
fi

# 3. /odm/lib64/camera ISP tuning binaries (content + vendor_file label).
for LENS in main wide tele; do
    NAME="com.qti.tuned.lighthouse${LENS}.bin"
    if [ -f "$ODM_ROOT/lib64/camera/$NAME" ]; then
        ensure_payload_file "$ODM_ROOT/lib64/camera/$NAME" "/odm/lib64/camera/$NAME" u:object_r:vendor_file:s0 ||
            record_payload_failure "camera tuning: $NAME"
    fi
done

# 4. Remaining /odm/lib64 SP-HAL libraries.
for NAME in libAlgoInterface.so libmsnativefilter.so; do
    ensure_payload_file "$ODM_ROOT/lib64/$NAME" "/odm/lib64/$NAME" u:object_r:same_process_hal_file:s0 ||
        record_payload_failure "shared camera library: $NAME"
done

# Dynamic OpenGate UI layer: enabled only after the live CameraHWConfiguration.config is verified to carry
# the OpenGate rows and vendor_configs_file label; otherwise revoke any metamodule UI redirection.
OG_SRC=$MODDIR/payload/og/camera.oemlayer.uilayer.so
UI_STOCK=$MODDIR/merged/camera.oemlayer.uilayer.stock
if [ -f "$MODDIR/merged/og_ready" ] && [ -f "$UIOUT" ] && [ -f "$HWOUT" ] &&
   cmp -s "$HWOUT" "$HWCFG" && has_label "$HWCFG" vendor_configs_file; then
    if is_nomount_active && { ! cmp -s "$UIOUT" "$UILAYER" || ! has_label "$UILAYER" vendor_file; }; then
        "$NM_BIN" rule add "$UILAYER" "$UIOUT" >> "$LOG" 2>&1 || true
    fi
    if ! cmp -s "$UIOUT" "$UILAYER" || ! has_label "$UILAYER" vendor_file; then
        ensure_payload_file "$UIOUT" "$UILAYER" u:object_r:vendor_file:s0 ||
            record_payload_failure "OpenGate user interface layer"
    fi
elif [ -f "$OG_SRC" ] && cmp -s "$OG_SRC" "$UILAYER"; then
    restore_stock_file "$UILAYER" "$UI_STOCK" "$OG_SRC" u:object_r:vendor_file:s0 ||
        record_payload_failure "restore stock interface after OpenGate disable"
fi

remove_odm_umounts
log "polaroid=$(ls -lZ /odm/etc/camera/meishe_lut/polaroid_sdr.mslut 2>&1)"
log "host_film=$(ls -lZ /odm/etc/camera/meishe_lut/fuji-nc.bin 2>&1)"
log "lib_algo=$(ls -lZ /odm/lib64/libAlgoInterface.so 2>&1)"
log "post-mount reconciliation finished; required payload failures=$required_payload_failures"
[ "$required_payload_failures" -eq 0 ]
