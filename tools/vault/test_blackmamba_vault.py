import io
import json
import os
from pathlib import Path
import tarfile
import tempfile
import unittest
from types import SimpleNamespace
from contextlib import redirect_stdout
from unittest.mock import patch

import blackmamba_vault as vault


class VaultTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.source = self.root / "synthetic"
        self.source.mkdir()
        (self.source / "document.txt").write_bytes(b"synthetic fixture only")
        self.profile = {"schema_version": 2, "current_email": "test@example.invalid"}

    def archive(self, profile=None):
        out = io.BytesIO()
        vault.write_archive(out, self.profile if profile is None else profile, [self.source])
        return out.getvalue()

    def test_plan_is_metadata_only(self):
        with patch.object(Path, "open", side_effect=AssertionError("Unexpected file read")):
            result = vault.inventory([self.source])
        self.assertEqual((result.files, len(result.entries)), (1, 2))
        self.assertEqual(result.bytes, len(b"synthetic fixture only"))

    def test_budget_entries(self):
        with self.assertRaises(ValueError):
            vault.inventory([self.source], max_entries=1)

    def test_budget_bytes(self):
        with self.assertRaises(ValueError):
            vault.inventory([self.source], max_bytes=1)

    def test_duplicate_sources(self):
        with self.assertRaises(ValueError):
            vault.input_sources([str(self.source), str(self.source / "document.txt")], self.root / "vault")

    def test_reject_vault_root(self):
        with self.assertRaises(ValueError):
            vault.input_sources([str(self.root)], self.root / "vault")

    def test_source_change(self):
        plan = vault.inventory([self.source])
        (self.source / "document.txt").write_bytes(b"changed")
        with self.assertRaises(ValueError):
            vault.write_archive(io.BytesIO(), self.profile, [self.source], plan)

    def test_symlink(self):
        (self.source / "link").symlink_to(self.source / "document.txt")
        with self.assertRaises(ValueError):
            vault.inventory([self.source])

    def test_roundtrip(self):
        dst = self.root / "restored"
        dst.mkdir()
        n, _ = vault.consume_archive(io.BytesIO(self.archive()), dst)
        self.assertEqual(n, 2)
        target = dst / "files" / "synthetic" / "document.txt"
        self.assertEqual(target.read_bytes(), b"synthetic fixture only")
        self.assertEqual(target.stat().st_mode & 0o777, 0o600)
        self.assertEqual(json.loads((dst / "profile.json").read_text())["schema_version"], 2)

    def test_legacy_profile(self):
        n, _ = vault.consume_archive(io.BytesIO(self.archive({"schema_version": 1, "current_email": "test@example.invalid"})))
        self.assertEqual(n, 2)

    def test_invalid_profile(self):
        with self.assertRaises(ValueError):
            vault.consume_archive(io.BytesIO(self.archive({"schema_version": 99, "current_email": "invalid"})))

    def test_restore_budget(self):
        with self.assertRaises(ValueError):
            vault.consume_archive(io.BytesIO(self.archive()), max_entries=1)

    def test_invalid_paths(self):
        for name in ("../escape", "/absolute", "files/../../escape", "files/a\\b", "other.txt"):
            with self.subTest(name=name), self.assertRaises(ValueError):
                vault.safe_parts(name)

    def test_archive_symlink(self):
        out = io.BytesIO()
        with tarfile.open(fileobj=out, mode="w") as a:
            info = tarfile.TarInfo("files/link")
            info.type, info.linkname = tarfile.SYMTYPE, "/tmp"
            a.addfile(info)
        with self.assertRaises(ValueError):
            vault.consume_archive(io.BytesIO(out.getvalue()))

    def test_duplicate_archive_entry(self):
        out = io.BytesIO()
        with tarfile.open(fileobj=out, mode="w") as a:
            for _ in range(2):
                info = tarfile.TarInfo("files/dup")
                a.addfile(info, io.BytesIO())
        with self.assertRaises(ValueError):
            vault.consume_archive(io.BytesIO(out.getvalue()))

    def test_ciphertext_replication(self):
        # Synthetic bytes only; this verifies copy/checksum, not age authentication.
        source = self.root / "source.tar.age"
        source.write_bytes(b"fake synthetic ciphertext fixture")
        dest = self.root / "replica.tar.age"
        vault.copy_ciphertext(source, dest, vault.digest(source))
        self.assertEqual(source.read_bytes(), dest.read_bytes())
        self.assertEqual(vault.check_checksum(dest), "match")
        dest.write_bytes(b"modified")
        self.assertEqual(vault.check_checksum(dest), "mismatch")

    def test_no_overwrite(self):
        source = self.root / "source.tar.age"
        source.write_bytes(b"fixture")
        dest = self.root / "replica.tar.age"
        dest.write_bytes(b"preserve this exact original")
        with self.assertRaises(FileExistsError):
            vault.copy_ciphertext(source, dest)
        self.assertEqual(dest.read_bytes(), b"preserve this exact original")

    def test_wrong_expected_checksum(self):
        source = self.root / "source.tar.age"
        source.write_bytes(b"fixture")
        dest = self.root / "replica.tar.age"
        with self.assertRaises(RuntimeError):
            vault.copy_ciphertext(source, dest, "0" * 64)
        self.assertFalse(dest.exists())
        self.assertTrue(source.exists())

    def test_missing_checksum(self):
        path = self.root / "source.tar.age"
        path.write_bytes(b"fixture")
        self.assertEqual(vault.check_checksum(path), "missing")

    def test_insufficient_space(self):
        with patch.object(vault.shutil, "disk_usage", return_value=type("Disk", (), {"free": 1})()):
            with self.assertRaises(RuntimeError):
                vault.require_space(self.root, 16)

    def test_checksum_symlink(self):
        path = self.root / "source.tar.age"
        path.write_bytes(b"fixture")
        vault.checksum_path(path).symlink_to(path)
        with self.assertRaises(ValueError):
            vault.check_checksum(path)

    def test_cancel_create_before_credentials(self):
        args = SimpleNamespace(source=[], max_entries=10, max_bytes=1024)
        with patch.object(vault, 'ROOT', self.root / 'vault'), patch.object(vault, 'require_age', return_value='age'), patch('builtins.input', return_value='y'), patch.object(vault.getpass, 'getpass', side_effect=AssertionError('Unexpected prompt')), redirect_stdout(io.StringIO()):
            vault.create(args)
        self.assertEqual(list((self.root / 'vault').iterdir()), [])

    def test_archive_symlink_rejected(self):
        source = self.root / 'source.tar.age'
        source.write_bytes(b'fixture')
        link = self.root / 'linked.tar.age'
        link.symlink_to(source)
        with self.assertRaises(ValueError):
            vault.archive_arg(str(link))


if __name__ == "__main__":
    unittest.main()
