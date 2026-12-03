"""Ensure the build output uses the version and application identity declared in the manifest."""
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

ANDROID = "{http://schemas.android.com/apk/res/android}"
manifest = ET.parse("app/src/main/AndroidManifest.xml").getroot()
actual = re.search(
    r"^package: name='([^']+)' versionCode='([0-9]+)' versionName='([^']+)'",
    Path(sys.argv[1]).read_text(), re.M,
)
expected = (
    manifest.get("package"), manifest.get(ANDROID + "versionCode"),
    manifest.get(ANDROID + "versionName"),
)
if not actual or actual.groups() != expected:
    raise SystemExit(f"APK metadata did not match manifest: {expected}")
if expected[0] != "com.flipyear.album" or int(expected[1]) <= 23:
    raise SystemExit("Legacy package identity or upgrade version is invalid")
print(f"Verified {expected[0]} {expected[2]} ({expected[1]})")
