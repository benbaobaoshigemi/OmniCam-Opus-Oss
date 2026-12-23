# 3:2 photo sizes for CameraHWConfiguration.config.
# The HAL advertises no 1.5 photo size, so the camera app finds nothing for ratio "3_2".
# Adds one 3:2 size to every lens' custom size list (and the global list), and a "_3" (3:2) entry to every
# operation mode 8009 row of [OemSupportedCustomInfoSizes0]. Heights are multiples of 8 like the 16:9 / wide rows.
# Also adds a 3:2 pair to every [OemSupportedCustomRAWFullSizes] row (the size list GR mode reads).
# Prints "<sections> <rows> <raw rows>" on stderr; the caller expects "8 8 6" on the ROM 17.0.1.200 file.

function height(w) {
    if (w == 4080) return 2720
    if (w == 4096) return 2728
    if (w == 4000) return 2664
    if (w == 1920) return 1280
    return 0
}

function spec(name) {
    # 1920x1280 is the preview / metadata size of 3:2 (4:3 has 1920x1440, 16:9 1920x1080); without it the only
    # 1.5 stream is 720x480, which the app picks for the preview and the RAW node overruns.
    if (name == "[SupportedImageSizes]") return "4080 4096 4000 1920"
    if (name == "[SupportedCustomImageSizeslighthousemain]") return "4080"
    if (name == "[SupportedCustomImageSizeslighthousewide]" || name == "[SupportedCustomImageSizeslighthousetele]" || name == "[SupportedCustomImageSizeslighthouseultratele]" || name == "[SupportedCustomImageSizes4SatR]") return "4096"
    if (name == "[SupportedCustomImageSizes2SatR]" || name == "[SupportedCustomImageSizes3SatR]") return "4096 4000"
    return ""
}

function flush(   n, widths, i, h) {
    if (target == "") return
    n = split(target, widths, " ")
    for (i = 1; i <= n; i++) {
        h = height(widths[i] + 0)
        printf "    ImageSizes[%d] = %d; %d    # 3:2          oplus rear photo\n", maxidx + i, widths[i], h
    }
    printf "%s", held
    sections++
    target = ""; held = ""
}

/^\[/ {
    flush()
    section = $0
    sub(/[ \t\r]+$/, "", section)
    target = spec(section)
    maxidx = -1
    held = ""
    print
    next
}

target != "" {
    if (match($0, /^[ \t]*ImageSizes\[[0-9]+\]/)) {
        idx = $0
        sub(/^[ \t]*ImageSizes\[/, "", idx); sub(/\].*/, "", idx)
        if (idx + 0 > maxidx) maxidx = idx + 0
        printf "%s", held
        held = ""
        print
    } else {
        held = held $0 "\n"
    }
    next
}

# GR mode takes its photo size from the HAL tag com.oplus.custom.support.raw.size: one more width/height pair.
section == "[OemSupportedCustomRAWFullSizes]" && /^[ \t]*Size\[[^]]+\][ \t]*=/ {
    line = $0
    sub(/[ \t\r]+$/, "", line)
    body = line
    sub(/^[^=]*=[ \t]*/, "", body)
    split(body, f, ";")
    w = f[1] + 0
    if (w == 8160) rawh = 5440
    else if (w == 8192) rawh = 5464
    else rawh = 0
    if (rawh > 0) {
        print line ";  " w ";  " rawh
        rawrows++
        next
    }
}

section == "[OemSupportedCustomInfoSizes0]" && /^[ \t]*ImageSizes\[[0-9]+\][ \t]*=[ \t]*8009,/ {
    line = $0
    sub(/[ \t\r]+$/, "", line)
    body = line
    sub(/^[^=]*=[ \t]*/, "", body)
    colon = (body ~ /:$/) ? ":" : ""
    sub(/:$/, "", body)
    split(body, f, ",")
    key = f[2]; size = f[3]
    w = size; sub(/[xX].*/, "", w)
    if (key ~ /_0$/ && height(w + 0) > 0) {
        prefix = key; sub(/_0$/, "", prefix)
        sub(/:$/, "", line)
        print line "," prefix "_3," w "X" height(w + 0) colon
        rows++
        next
    }
}

{ print }

END {
    flush()
    print sections + 0, rows + 0, rawrows + 0 > "/dev/stderr"
}
