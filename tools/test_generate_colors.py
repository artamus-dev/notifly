import math
import re
import unittest
from pathlib import Path

COLOR_KT = Path(__file__).resolve().parent.parent / "shared/src/commonMain/kotlin/ph/notifly/ui/theme/Color.kt"
# Measured with CAM16-UCS (sRGB viewing conditions): the old eight-hue palette bottomed out at 11.1.
MIN_DISTANCE_ALL, MIN_DISTANCE_FIRST_EIGHT, MIN_COUNT, MIN_CONTRAST = 14.0, 17.0, 16, 3.0

M16 = ((0.401288, 0.650173, -0.051461), (-0.250268, 1.204414, 0.045854), (-0.002079, 0.048952, 0.953127))
LA, YB, SURROUND_C = 200 / math.pi * 0.18418651851244416, 20.0, 0.69
N = YB / 100
Z = 1.48 + math.sqrt(N)
NBB = 0.725 * N ** -0.2
K = 1 / (5 * LA + 1)
FL = 0.2 * K ** 4 * 5 * LA + 0.1 * (1 - K ** 4) ** 2 * (5 * LA) ** (1 / 3)
D = 1 - 1 / 3.6 * math.exp((-LA - 42) / 92)


def linear(channel):
    channel /= 255
    return channel / 12.92 if channel <= 0.04045 else ((channel + 0.055) / 1.055) ** 2.4


def xyz(hex_colour):
    r, g, b = (linear(int(hex_colour[i:i + 2], 16)) for i in (1, 3, 5))
    return (0.41233895 * r + 0.35762064 * g + 0.18051042 * b, 0.2126 * r + 0.7152 * g + 0.0722 * b,
            0.01932141 * r + 0.11916382 * g + 0.95034478 * b)


def adapt(value):
    t = (FL * abs(value) / 100) ** 0.42
    return math.copysign(400 * t / (t + 27.13), value) + 0.1


def achromatic(adapted):
    return (2 * adapted[0] + adapted[1] + 0.05 * adapted[2] - 0.305) * NBB


def cone_responses(x, y, z, gain):
    return [adapt((m[0] * x + m[1] * y + m[2] * z) * g) for m, g in zip(M16, gain)]


WHITE = [sum(m[i] * w for i, w in enumerate((95.047, 100.0, 108.883))) for m in M16]
GAIN = [100 / w * D + 1 - D for w in WHITE]
WHITE_A = achromatic([adapt(w * g) for w, g in zip(WHITE, GAIN)])


def cam16_ucs(hex_colour):
    adapted = cone_responses(*(v * 100 for v in xyz(hex_colour)), GAIN)
    a = adapted[0] - 12 * adapted[1] / 11 + adapted[2] / 11
    b = (adapted[0] + adapted[1] - 2 * adapted[2]) / 9
    j = 100 * (achromatic(adapted) / WHITE_A) ** (SURROUND_C * Z)
    hue = math.atan2(b, a)
    t = 50000 / 13 * NBB * 0.25 * (math.cos(hue + 2) + 3.8) * math.hypot(a, b) / (adapted[0] + adapted[1] + 21 / 20 * adapted[2])
    colourfulness = t ** 0.9 * (1.64 - 0.29 ** N) ** 0.73 * math.sqrt(j / 100) * FL ** 0.25
    m = math.log(1 + 0.0228 * colourfulness) / 0.0228
    return 1.7 * j / (1 + 0.007 * j), m * math.cos(hue), m * math.sin(hue)


def min_distance(colours):
    points = [cam16_ucs(c) for c in colours]
    return min(math.dist(points[i], points[j]) for i in range(len(points)) for j in range(i + 1, len(points)))


def contrast(a, b):
    ya, yb = xyz(a)[1], xyz(b)[1]
    return (max(ya, yb) + 0.05) / (min(ya, yb) + 0.05)


def hexes(block):
    return ["#" + h[2:] for h in re.findall(r"Color\(0x([0-9A-Fa-f]{8})\)", block)]


class CategoryPaletteTest(unittest.TestCase):
    source = COLOR_KT.read_text(encoding="utf-8")

    def test_every_palette_has_distinct_readable_categories(self):
        for name in ("Ube", "Evergreen", "Slate", "Clay"):
            for mode in ("Light", "Dark"):
                with self.subTest(palette=name, mode=mode):
                    accents = re.search(rf"private val {name}{mode}Accents = NotiflyAccents\((.*?)\n\)", self.source, re.S).group(1)
                    scheme = re.search(rf"private val {name}{mode} = {mode.lower()}ColorScheme\((.*?)\n\)", self.source, re.S).group(1)
                    categories = hexes(accents.split("listOf(")[-1])
                    self.assertGreaterEqual(len(categories), MIN_COUNT)
                    self.assertEqual(len(categories), len(set(categories)))
                    self.assertGreaterEqual(min_distance(categories), MIN_DISTANCE_ALL)
                    self.assertGreaterEqual(min_distance(categories[:8]), MIN_DISTANCE_FIRST_EIGHT)
                    for role in ("surfaceContainerHigh", "surfaceContainerHighest"):
                        surface = hexes(re.search(rf"{role} = (Color\(0x\w{{8}}\))", scheme).group(1))[0]
                        for colour in categories:
                            self.assertGreaterEqual(contrast(colour, surface), MIN_CONTRAST, f"{colour} on {role}")


if __name__ == "__main__":
    unittest.main()
