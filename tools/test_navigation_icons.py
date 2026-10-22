"""Navigation selection must change the icon shape as well as its tint."""
from pathlib import Path
import re
import unittest
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
ANDROID = "{http://schemas.android.com/apk/res/android}"


class NavigationIconsTest(unittest.TestCase):
    def test_navigation_icon_pairs_have_distinct_shapes(self):
        source = (ROOT / "shared/src/commonMain/kotlin/ph/notifly/ui/NotiflyApp.kt").read_text()
        pairs = re.findall(r"Res.drawable.(symbol_\w+) to Res.drawable.(symbol_\w+)", source)
        self.assertTrue(pairs, "No navigation icon pairs found")
        drawables = ROOT / "shared/src/commonMain/composeResources/drawable"
        for outlined, filled in pairs:
            with self.subTest(icon=outlined):
                paths = [
                    [node.attrib[ANDROID + "pathData"] for node in ET.parse(drawables / (name + ".xml")).iter("path")]
                    for name in (outlined, filled)
                ]
                self.assertNotEqual(*paths, "Active and inactive icons must look different")


if __name__ == "__main__":
    unittest.main()
