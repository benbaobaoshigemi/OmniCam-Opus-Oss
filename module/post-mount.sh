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

bind_library() {
    NAME=$1
    LABEL=${2:-u:object_r:same_process_hal_file:s0}
    TYPE=${LABEL#*:}; TYPE=${TYPE#*:}; TYPE=${TYPE%%:*}
    SOURCE="$ODM_ROOT/lib64/$NAME"
    TARGET="/odm/lib64/$NAME"
    if [ ! -f "$SOURCE" ] || [ ! -f "$TARGET" ]; then
        log "lib bind skip $TARGET"
        return 1
    fi
    chown root:root "$SOURCE"
    chmod 0644 "$SOURCE"
    chcon "$LABEL" "$SOURCE" 2>>"$LOG" || true
    if ! has_label "$SOURCE" "$TYPE"; then
        log "lib label FAIL $SOURCE ($TYPE)"
        return 1
    fi
    if mount --bind "$SOURCE" "$TARGET" >> "$LOG" 2>&1; then
        if has_label "$TARGET" "$TYPE"; then
            log "lib bind ok $TARGET"
            return 0
        fi
        umount -l "$TARGET" >> "$LOG" 2>&1 || true
        log "lib target label FAIL $TARGET ($TYPE)"
        return 1
    fi
    log "lib bind FAIL $TARGET"
    return 1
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

bind_merged_dir() {
    LIVE=$1
    EXTRA=$2
    DEST=$3
    TARGET=$4
    log "merge $TARGET from $LIVE"
    if [ ! -d "$LIVE" ]; then
        log "missing live $LIVE"
        return 0
    fi
    rm -rf "$DEST"
    mkdir -p "$DEST"
    cp -a "$LIVE"/. "$DEST"/
    if [ -d "$EXTRA" ]; then
        cp -a "$EXTRA"/. "$DEST"/
    fi
    label_tree "$DEST"
    if ! has_label "$DEST" vendor_configs_file; then
        log "dir label FAIL $DEST"
        return 1
    fi
    log "live_count=$(ls "$LIVE" | wc -l) merged_count=$(ls "$DEST" | wc -l)"
    if mount --bind "$DEST" "$TARGET" >> "$LOG" 2>&1; then
        log "dir bind ok $TARGET"
    else
        log "dir bind FAIL $TARGET"
    fi
}

HWCFG=/odm/etc/camera/CameraHWConfiguration.config
HWOUT=$ODM_ROOT/etc/camera/CameraHWConfiguration.config
UILAYER=/odm/lib64/camera.oemlayer.uilayer.so
UIOUT=$ODM_ROOT/lib64/camera.oemlayer.uilayer.so

# Safety net if dynamic HW config was written after nm module load (UI layer waits until HW config is verified below).
if is_nomount_active && [ -f "$HWOUT" ] && ! cmp -s "$HWOUT" "$HWCFG"; then
    "$NM_BIN" rule add "$HWCFG" "$HWOUT" >> "$LOG" 2>&1 || true
fi

# 1. /odm/etc static configs, audio, gamma, meishe_lut, and basictone (content + vendor_configs_file label).
ETC_MOUNTED=1
for NAME in camera_unit_config camera_unit_feature_config.protobuf oplus_camera_config oplus_camera_algo_switch_config oplus_camera_aps_config oplus_camera_preview_decision_config.json; do
    if ! cmp -s "$ODM_ROOT/etc/camera/config/$NAME" "/odm/etc/camera/config/$NAME" ||
       ! has_label "/odm/etc/camera/config/$NAME" vendor_configs_file; then
        ETC_MOUNTED=0
        break
    fi
done
if [ "$ETC_MOUNTED" = "1" ]; then
    for NAME in gamma_preview_sdr_conf.json gamma_quick_sdr_conf.json gamma_preview_hdr_conf.json; do
        if ! cmp -s "$ODM_ROOT/etc/camera/$NAME" "/odm/etc/camera/$NAME" ||
           ! has_label "/odm/etc/camera/$NAME" vendor_configs_file; then
            ETC_MOUNTED=0
            break
        fi
    done
fi
if [ "$ETC_MOUNTED" = "1" ]; then
    if ! cmp -s "$ODM_ROOT/etc/audio/audio_policy_volumes.xml" /odm/etc/audio/audio_policy_volumes.xml ||
       ! has_label /odm/etc/audio/audio_policy_volumes.xml vendor_configs_file ||
       ! cmp -s "$ODM_ROOT/etc/camera/meishe_lut/polaroid_sdr.mslut" /odm/etc/camera/meishe_lut/polaroid_sdr.mslut ||
       [ ! -s /odm/etc/camera/meishe_lut/fuji-nc.bin ] ||
       ! has_label /odm/etc/camera/meishe_lut/polaroid_sdr.mslut vendor_configs_file ||
       ! cmp -s "$ODM_ROOT/etc/camera/basictone/setting_Retro/SimTool_Master.ini" /odm/etc/camera/basictone/setting_Retro/SimTool_Master.ini ||
       ! cmp -s "$ODM_ROOT/etc/camera/basictone/setting/SimTool_Palette_Photo_Normal.ini" /odm/etc/camera/basictone/setting/SimTool_Palette_Photo_Normal.ini ||
       [ ! -d /odm/etc/camera/basictone/setting ] ||
       ! has_label /odm/etc/camera/basictone/setting_Retro/SimTool_Master.ini vendor_configs_file ||
       ! has_label /odm/etc/camera/basictone/setting/SimTool_Palette_Photo_Normal.ini vendor_configs_file ||
       ! cmp -s "$ODM_ROOT/etc/camera/basictone/lmt/LMTPhotoLut0" /odm/etc/camera/basictone/lmt/LMTPhotoLut0 ||
       ! has_label /odm/etc/camera/basictone/lmt/LMTPhotoLut0 vendor_configs_file; then
        ETC_MOUNTED=0
    fi
fi

if [ "$ETC_MOUNTED" != "1" ]; then
    for NAME in camera_unit_config camera_unit_feature_config.protobuf oplus_camera_config oplus_camera_algo_switch_config oplus_camera_aps_config oplus_camera_preview_decision_config.json; do
        bind_file "$ODM_ROOT/etc/camera/config/$NAME" "/odm/etc/camera/config/$NAME" || true
    done
    bind_file "$ODM_ROOT/etc/audio/audio_policy_volumes.xml" /odm/etc/audio/audio_policy_volumes.xml || true
    bind_merged_dir /odm/etc/camera/meishe_lut "$ODM_ROOT/etc/camera/meishe_lut" "$MODDIR/merged/meishe_lut" /odm/etc/camera/meishe_lut
    bind_merged_dir /odm/etc/camera/basictone "$ODM_ROOT/etc/camera/basictone" "$MODDIR/merged/basictone" /odm/etc/camera/basictone
    for NAME in gamma_preview_sdr_conf.json gamma_quick_sdr_conf.json gamma_preview_hdr_conf.json; do
        bind_file "$ODM_ROOT/etc/camera/$NAME" "/odm/etc/camera/$NAME" || true
    done
fi

# Dynamic CameraHWConfiguration.config: checked independently so install-time image or partial metamodules still get it.
if [ -f "$HWOUT" ]; then
    if ! cmp -s "$HWOUT" "$HWCFG" || ! has_label "$HWCFG" vendor_configs_file; then
        bind_file "$HWOUT" "$HWCFG" || true
    fi
fi

# 2. /odm/lib64 BasicTone router & backends (must precede child binds under /odm/lib64 so any overlay
# mount or rollback happens first): when no metamodule created the new X9/X10 backend paths, stage only
# the 3 BasicTone libraries (~1.1 MB) in a tmpfs lowerdir (avoiding f2fs/fscrypt overlayfs rejection and
# avoiding accidental exposure of unstaged files) and overlay /odm/lib64; never bind the router without
# both backends present and labeled.
LIB_OVERLAY=0
BT_LOWER=$MODDIR/merged/bt_lower
BT_STOCK=$MODDIR/merged/libBasicTonePhoto.stock

rollback_router() {
    REASON=$1
    if [ "$LIB_OVERLAY" = "1" ]; then
        umount -l /odm/lib64 >> "$LOG" 2>&1 || true
        umount -l "$BT_LOWER" >> "$LOG" 2>&1 || true
        LIB_OVERLAY=0
    fi
    if cmp -s "$ODM_ROOT/lib64/libBasicTonePhoto.so" /odm/lib64/libBasicTonePhoto.so ||
       ! has_label /odm/lib64/libBasicTonePhoto.so same_process_hal_file; then
        restore_stock_file /odm/lib64/libBasicTonePhoto.so "$BT_STOCK" "$ODM_ROOT/lib64/libBasicTonePhoto.so" u:object_r:same_process_hal_file:s0 || true
    fi
    if ! cmp -s "$ODM_ROOT/lib64/libBasicTonePhoto.so" /odm/lib64/libBasicTonePhoto.so &&
       has_label /odm/lib64/libBasicTonePhoto.so same_process_hal_file; then
        log "basictone router FAIL: $REASON, restored stock libBasicTonePhoto.so"
    else
        log "basictone router FAIL: $REASON, stock libBasicTonePhoto.so rollback incomplete"
    fi
}

if [ ! -f /odm/lib64/libBasicTonePhotoX9.so ] || [ ! -f /odm/lib64/libBasicTonePhotoX10.so ]; then
    mkdir -p "$BT_LOWER"
    if mount -t tmpfs -o size=4M,mode=0755 ricoh_pop_bt "$BT_LOWER" >> "$LOG" 2>&1; then
        chcon u:object_r:vendor_file:s0 "$BT_LOWER" 2>>"$LOG" || true
        STAGE_OK=1
        for NAME in libBasicTonePhoto.so libBasicTonePhotoX9.so libBasicTonePhotoX10.so; do
            if cp -f "$ODM_ROOT/lib64/$NAME" "$BT_LOWER/$NAME" 2>>"$LOG"; then
                chown root:root "$BT_LOWER/$NAME"
                chmod 0644 "$BT_LOWER/$NAME"
                chcon u:object_r:same_process_hal_file:s0 "$BT_LOWER/$NAME" 2>>"$LOG" || true
                if ! has_label "$BT_LOWER/$NAME" same_process_hal_file; then
                    STAGE_OK=0
                    break
                fi
            else
                STAGE_OK=0
                break
            fi
        done
        if [ "$STAGE_OK" = "1" ] &&
           mount -t overlay ricoh_pop_x9u -o "lowerdir=$BT_LOWER:/odm/lib64" /odm/lib64 >> "$LOG" 2>&1; then
            LIB_OVERLAY=1
            log "lib64 fallback overlay ok"
        else
            umount -l "$BT_LOWER" >> "$LOG" 2>&1 || true
        fi
    fi
fi

if [ -f /odm/lib64/libBasicTonePhotoX9.so ] && [ -f /odm/lib64/libBasicTonePhotoX10.so ]; then
    BACKENDS_OK=1
    for NAME in libBasicTonePhotoX9.so libBasicTonePhotoX10.so; do
        if ! cmp -s "$ODM_ROOT/lib64/$NAME" "/odm/lib64/$NAME" ||
           ! has_label "/odm/lib64/$NAME" same_process_hal_file; then
            bind_library "$NAME" u:object_r:same_process_hal_file:s0 || BACKENDS_OK=0
        fi
    done
    if [ "$BACKENDS_OK" = "1" ]; then
        if ! cmp -s "$ODM_ROOT/lib64/libBasicTonePhoto.so" /odm/lib64/libBasicTonePhoto.so ||
           ! has_label /odm/lib64/libBasicTonePhoto.so same_process_hal_file; then
            if ! bind_library libBasicTonePhoto.so u:object_r:same_process_hal_file:s0; then
                rollback_router "router bind/label failed"
            fi
        fi
    else
        rollback_router "X9/X10 backend bind/label failed"
    fi
else
    rollback_router "missing X9/X10 backends in /odm/lib64"
fi

# 3. /odm/lib64/camera ISP tuning binaries (content + vendor_file label).
ISP_MOUNTED=1
for LENS in main wide tele; do
    NAME="com.qti.tuned.lighthouse${LENS}.bin"
    if ! cmp -s "$ODM_ROOT/lib64/camera/$NAME" "/odm/lib64/camera/$NAME" ||
       ! has_label "/odm/lib64/camera/$NAME" vendor_file; then
        ISP_MOUNTED=0
        bind_file "$ODM_ROOT/lib64/camera/$NAME" "/odm/lib64/camera/$NAME" u:object_r:vendor_file:s0 || true
    fi
done

# 4. Remaining /odm/lib64 SP-HAL libraries.
for NAME in libAlgoInterface.so libmsnativefilter.so; do
    if ! cmp -s "$ODM_ROOT/lib64/$NAME" "/odm/lib64/$NAME" ||
       ! has_label "/odm/lib64/$NAME" same_process_hal_file; then
        bind_library "$NAME" u:object_r:same_process_hal_file:s0 || true
    fi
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
        bind_library camera.oemlayer.uilayer.so u:object_r:vendor_file:s0 || true
    fi
elif [ -f "$OG_SRC" ] && cmp -s "$OG_SRC" "$UILAYER"; then
    restore_stock_file "$UILAYER" "$UI_STOCK" "$OG_SRC" u:object_r:vendor_file:s0 || true
fi

remove_odm_umounts
log "polaroid=$(ls -lZ /odm/etc/camera/meishe_lut/polaroid_sdr.mslut 2>&1)"
log "host_film=$(ls -lZ /odm/etc/camera/meishe_lut/fuji-nc.bin 2>&1)"
log "retro_ini=$(ls -lZ /odm/etc/camera/basictone/setting_Retro/SimTool_Master.ini 2>&1)"
log "host_setting=$(ls -dZ /odm/etc/camera/basictone/setting 2>&1)"
log "lib_x10=$(ls -lZ /odm/lib64/libBasicTonePhotoX10.so 2>&1)"
log "lib_algo=$(ls -lZ /odm/lib64/libAlgoInterface.so 2>&1)"
log "post-mount end (etc=$ETC_MOUNTED isp=$ISP_MOUNTED lib_overlay=$LIB_OVERLAY)"
