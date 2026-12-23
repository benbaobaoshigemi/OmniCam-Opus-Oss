# Install exactly the release wrapper's verified APK when the module is flashed.
# The installed Settings app is never uninstalled on failure.
PACKAGE=local.jiege.camera
MANIFEST="$MODPATH/omnicam-apk.properties"
HAVE=$(dumpsys package "$PACKAGE" 2>/dev/null | sed -n 's/.*versionCode=\([0-9]*\).*/\1/p' | head -n 1)
WANT=$(sed -n 's/^versionCode=//p' "$MODPATH/module.prop")
set -- "$MODPATH"/omnicam-muse-*.apk

if [ "$#" -ne 1 ] || [ ! -f "$1" ] || [ ! -f "$MANIFEST" ]; then
    abort "Expected one module APK and its release manifest."
fi
APK=$1
APK_NAME=$(sed -n 's/^file=//p' "$MANIFEST")
APK_PACKAGE=$(sed -n 's/^package=//p' "$MANIFEST")
APK_VERSION=$(sed -n 's/^versionCode=//p' "$MANIFEST")
APK_HASH=$(sed -n 's/^sha256=//p' "$MANIFEST")
case "$WANT" in ''|*[!0-9]*) abort "Invalid module versionCode." ;; esac
case "$APK_HASH" in ''|*[!0-9a-f]*) abort "Invalid APK digest." ;; esac
if [ "$APK_NAME" != "${APK##*/}" ] || [ "$APK_PACKAGE" != "$PACKAGE" ] ||
   [ "$APK_VERSION" != "$WANT" ] || [ "${#APK_HASH}" -ne 64 ]; then
    abort "APK release manifest does not match this module."
fi

# Only the complete installed APK identity, never versionCode alone, makes a reinstall redundant.
ACTUAL=$(sha256sum "$APK") || abort "Cannot read packaged APK."
[ "${ACTUAL%% *}" = "$APK_HASH" ] || abort "APK does not match the checked release payload."
INSTALLED=$(pm path "$PACKAGE" 2>/dev/null)
case "$INSTALLED" in
    *'
'*) INSTALLED= ;; # split packages are not byte-identical to the single-file deliverable
    package:*) INSTALLED=${INSTALLED#package:} ;;
    *) INSTALLED= ;;
esac
if [ -n "$INSTALLED" ] && [ -f "$INSTALLED" ]; then
    PREVIOUS=$(sha256sum "$INSTALLED") || PREVIOUS=
    if [ "${PREVIOUS%% *}" = "$APK_HASH" ]; then
        ui_print "- Settings app: verified identical, kept installed copy"
        return 0
    fi
fi

STAGE_DIR=$(mktemp -d /data/local/tmp/omnicam-muse-XXXXXXXX) || abort "Cannot create APK staging directory."
STAGED="$STAGE_DIR/settings.apk"
if chmod 0755 "$STAGE_DIR" && cp "$APK" "$STAGED" && chmod 0644 "$STAGED"; then
    ACTUAL=$(sha256sum "$STAGED") || ACTUAL=
    if [ "${ACTUAL%% *}" = "$APK_HASH" ]; then
        RESULT=$(pm install -r "$STAGED" 2>&1)
        STATUS=$?
    else
        RESULT="APK does not match the checked release payload."
        STATUS=1
    fi
else
    RESULT="APK could not be staged."
    STATUS=1
fi
rm -f "$STAGED"
rmdir "$STAGE_DIR"
printf 'installed %s -> %s: %s\n' "${HAVE:-none}" "$WANT" "$RESULT" > "$MODPATH/install.log"
[ "$STATUS" -eq 0 ] || abort "Settings app install failed: $RESULT"
ui_print "- Settings app: $RESULT"
