"""Pack AnyCam Z8 KaijiMIPU tables and the sensor bridge profile for style_nikon.cpp."""
from pathlib import Path
import sys
import struct
import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import refs
sys.path.insert(0, str(refs.ANYCAM))
from anycam.engines import nikonz8 as z8
from anycam.core.color import ADOBE_TO_P3

# Indices are persisted by NikonStyle.
MODES = """standard neutral vivid portrait rich_tone_portrait landscape flat monochrome
deep_tone_monochrome flat_monochrome flexible dream morning pop sunday somber dramatic silence
bleach melancholic pure denim toy sepia blue red pink charcoal graphite binary carbon""".split()
SECTORS = "pa pb pc pd pe pf pk0 pk1 py0 py1 pg0 pg1 ph0 ph1 pyy pyc cg_dy".split()
CURVES = "cc10 cc11 cc2 cy10 cy11 yc10 yc11 ch10 ch11 yccc2 yccy2 yyc ch_c ch_s".split()


def pack(out):
    data = z8.load_z8_look(dcp_hint=refs.ADOBE_CAMERA_RAW / "CameraProfiles/Adobe Standard" / z8.Z8_DCP)
    d = data["adobe_profile"]
    with Path(out).open("wb") as f:
        def write(*values):
            for v in values:
                f.write(np.asarray(v, dtype="<f4").tobytes())
        f.write(struct.pack("<8sII", b"MCOLLOOK", 1, 21))
        write(d.cm, d.fm, d.hsm, ADOBE_TO_P3)
        for key in ("standard", "flexible"):
            t = z8._build_kaiji_tables(data, *z8.ALL_PCS[key], pc_key=key)
            write(t["lut1"][:, 0])
        for key in MODES:
            t = z8._build_kaiji_tables(data, *z8.ALL_PCS[key], pc_key=key)
            write(t["m1"], t["lut3"], t["m2_i"], t["yccmat_i"], t["yccmat_active"],
                  *(t["cpxs_" + k] for k in SECTORS + CURVES),
                  t["cpxs_yy"], t["ycgam"], t["ygam_y"], t["ygam_c"],
                  t["cmp1"], t["cmp2"], t["cmp_minofs"], t["cmp_maxofs"])
        base = z8._build_cpxs_base_tables(data["coef"], 14, apply_camera_m=False)
        write(*(base[k] for k in SECTORS[:6]))
        # The two saturation-dependent register groups are indexed by integer percent.
        for sat in range(-100, 101):
            idx = min(24, max(0, z8._round_div_denom(sat * 6, 25) + 12))
            t = z8._build_kaiji_tables(data, 12, -1, sat_idx=idx, pc_key="flexible", flex_sat=sat)
            write(t["m2_i"], t["cpxs_cc2"])
        f.write(data["coef"])


if __name__ == "__main__":
    pack(sys.argv[1])
