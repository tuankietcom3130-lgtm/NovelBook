import hashlib
import json
import sys
from pathlib import Path


apk = Path(sys.argv[1])
version_code = int(sys.argv[2])
if version_code <= 0:
    raise ValueError("APK versionCode must be positive")

with apk.open("rb") as stream:
    checksum = hashlib.file_digest(stream, "sha256").hexdigest()

apk.with_name("update.json").write_text(
    json.dumps({"versionCode": version_code, "apk": apk.name, "sha256": checksum}) + "\n",
    encoding="utf-8",
)
