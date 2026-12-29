# BlackMamba Vault — v2

Local-first encrypted recovery snapshots, independent of the public USB-C Bridge repository. The repository contains software and synthetic tests only; never commit vaults, profile records, recovery codes, private documents or passphrases.

## Architecture

- **Plan:** metadata-only inventory, scope deduplication, bounded traversal (100,000 entries, 16 GiB by default), 128 MiB reserved disk space. Files are opened only during creation and rechecked for changes. This is not an atomic filesystem snapshot.
- **Create:** explicit `CREAR` confirmation, private local data entry, streaming TAR to the established `age -p` tool, no plaintext TAR on disk, authentication and exclusive publication of a new snapshot. Original files are not deleted or modified.
- **Integrity:** ciphertext SHA-256 sidecars identify accidental corruption; authenticated decryption with age is required to establish integrity. Old schema v1 profiles remain readable.
- **Replicate:** select an existing directory yourself, type `REPLICAR`, authenticate source, copy ciphertext only, flush and independently re-read. Existing destinations are never overwritten. A different logical device is not proof of separate physical media.
- **Restore:** explicit `RESTAURAR`, new private directory, rejection of path traversal, special files, symbolic links and duplicate entries. Restored files are plaintext; device compromise remains a risk.
- **Audit:** local counters only with `--json`, never opens decrypted contents; checksum match alone is not authentication.

## Termux

```sh
pkg install python age
python blackmamba_vault.py doctor
python blackmamba_vault.py plan
python blackmamba_vault.py create
python blackmamba_vault.py list
python blackmamba_vault.py audit --json
```

To include documents, explicitly select a small folder you own using `plan --source "/path/to/folder"` and repeat the same selection with `create` only after reviewing the plan. Multiple `--source` flags are supported. No entire USB scan by default.

Use `verify "/path/to/vault.tar.age"`, `replicate "/path/to/vault.tar.age" --destination "/path/to/independent-mount"` and `restore "/path/to/vault.tar.age"` as appropriate. The destination must be an accessible existing directory, explicitly selected. Android SAF/external USB access depends on the device and is not implemented by this module. If direct access is unavailable, use an approved Android file manager to transfer the encrypted archive and sidecar; verify on the destination.

Store multiple authenticated snapshots on separate media, including an offline copy where practical. Keep the passphrase in a trusted password manager with a documented independent recovery plan, or a separate safe physical record. Do not store it alongside the vault. If you lose the passphrase, there is no recovery bypass. Never place the only copy of recovery material inside a vault whose passphrase you cannot independently recover. Test a small synthetic restore before storing real documents. No automatic uploads, account actions, deletions or synchronization.

## Tests

```sh
cd tools/vault
python -m unittest -v test_blackmamba_vault.py
```

22 local unit tests use synthetic fixtures (archive validation, source checks, budgets, cancellation, corruption and replica handling). These are not end-to-end cryptographic tests: interactive age encryption and recovery still need to be tested on the target device. No real account information appears in this repository. This is a modular prototype, not an independently audited password manager or forensic acquisition tool.

Official age docs: https://github.com/FiloSottile/age
