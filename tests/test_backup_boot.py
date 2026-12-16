from contextlib import redirect_stdout
import hashlib
import io
from pathlib import Path
import sys
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "scripts"))
from backup_boot import backup


class BootBackupTests(unittest.TestCase):
    def setUp(self):
        tmp = TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.out = Path(tmp.name) / "backup"
        self.metadata = [b"recovery", b"lavender", b"/dev/block/mmcblk0p60", b"67108864"]

    def test_rejects_unexpected_source_before_read(self):
        for i, invalid in enumerate([b"device", b"other", b"/dev/block/other", b"64"]):
            with self.subTest(field=i), patch("subprocess.check_output",
                    side_effect=self.metadata[:i] + [invalid]):
                with self.assertRaises(RuntimeError):
                    backup("adb", self.out)
                self.assertFalse(self.out.exists())

    def test_short_read_or_mismatched_digest(self):
        for raw in (b"short", bytes(67108864)):
            with patch("subprocess.check_output", side_effect=self.metadata + [b"bad", raw]):
                with self.assertRaises(RuntimeError):
                    backup("adb", self.out)
                self.assertFalse(self.out.exists())

    def test_stored_file(self):
        raw = bytes(67108864)
        digest = hashlib.sha256(raw).hexdigest().encode()
        with patch("subprocess.check_output", side_effect=self.metadata + [digest, raw]), \
                redirect_stdout(io.StringIO()):
            backup("adb", self.out)
        saved, = self.out.glob("*.img")
        self.assertEqual(saved.read_bytes(), raw)


if __name__ == "__main__":
    unittest.main()
