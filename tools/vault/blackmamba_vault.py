#!/usr/bin/env python3
"""BlackMamba Vault — local, immutable encrypted snapshots using age.
No network, no credentials in arguments, no automatic deletion of originals.
"""
from __future__ import annotations

import argparse
import datetime as dt
import getpass
import hashlib
import io
import json
import os
from pathlib import Path, PurePosixPath
import shutil
import stat
import subprocess
import sys
import tarfile
import tempfile
import uuid
from dataclasses import dataclass

VERSION = 2
ROOT = Path.home() / "BlackMambaVault"
CHUNK = 1024 * 1024
RESERVE = 128 * CHUNK
DEFAULT_ENTRIES = 100_000
DEFAULT_BYTES = 16 * 1024 * CHUNK

@dataclass(frozen=True)
class PlannedEntry:
    path: Path
    arcname: str
    fingerprint: tuple[int, ...]

@dataclass(frozen=True)
class BackupPlan:
    entries: list[PlannedEntry]
    bytes: int
    files: int

def fingerprint(st):
    return st.st_dev, st.st_ino, st.st_mode, st.st_size, st.st_mtime_ns, st.st_ctime_ns

def budget(value):
    n = int(value)
    if n < 1:
        raise argparse.ArgumentTypeError("El límite debe ser positivo.")
    return n

def require_space(directory: Path, needed: int):
    free = shutil.disk_usage(directory).free
    if free < needed + RESERVE:
        raise RuntimeError("Espacio insuficiente con reserva de 128 MiB. Selecciona menos archivos.")
    return free

def directory_sync(directory: Path):
    # Some removable filesystems/providers do not support directory fsync.
    fd = None
    try:
        fd = os.open(directory, os.O_RDONLY | getattr(os, "O_DIRECTORY", 0))
        os.fsync(fd)
        return True
    except OSError:
        return False
    finally:
        if fd is not None:
            os.close(fd)

def private_root() -> Path:
    ROOT.mkdir(mode=0o700, exist_ok=True)
    if ROOT.is_symlink() or not ROOT.is_dir():
        raise ValueError("La ubicación de la bóveda no es un directorio normal.")
    os.chmod(ROOT, 0o700)
    return ROOT

def require_age() -> str:
    if not sys.stdin.isatty():
        raise RuntimeError("Ejecuta desde una terminal interactiva, no por tubería ni en segundo plano.")
    tool = shutil.which("age")
    if not tool:
        raise RuntimeError("Falta age. En Termux: pkg install age python")
    return tool

def timestamp() -> str:
    return dt.datetime.now(dt.timezone.utc).strftime("%Y%m%dT%H%M%SZ")

def walk_source(path: Path):
    """Return directories/files, rejecting links, special files and cycles."""
    def visit(current: Path, depth: int):
        if depth > 64:
            raise ValueError("Profundidad máxima de 64 directorios.")
        mode = current.lstat().st_mode
        if stat.S_ISLNK(mode):
            raise ValueError("No se permiten enlaces simbólicos.")
        if stat.S_ISDIR(mode):
            yield current
            # Iterate rather than materializing a huge directory in RAM.
            with os.scandir(current) as children:
                for child in children:
                    yield from visit(Path(child.path), depth + 1)
        elif stat.S_ISREG(mode):
            yield current
        else:
            raise ValueError("Tipo de archivo no permitido.")
    yield from visit(path, 0)

def input_sources(raw: list[str], root: Path) -> list[Path]:
    paths = []
    labels = set()
    for value in raw:
        path = Path(os.path.abspath(os.path.expanduser(value)))
        if not path.exists() or path.is_symlink():
            raise ValueError("Origen inexistente o enlace simbólico.")
        resolved = path.resolve(strict=True)
        real_root = root.resolve()
        if real_root == resolved or real_root.is_relative_to(resolved) or resolved.is_relative_to(real_root):
            raise ValueError("No uses la propia bóveda como origen; evita copias recursivas.")
        if any(resolved.is_relative_to(p.resolve()) or p.resolve().is_relative_to(resolved) for p in paths):
            raise ValueError("Orígenes superpuestos: selecciona cada archivo o subárbol una sola vez.")
        if not path.name or path.name in labels:
            raise ValueError("Usa orígenes con nombres distintos.")
        labels.add(path.name)
        paths.append(path)
    return paths

def inventory(sources: list[Path], max_entries: int = DEFAULT_ENTRIES,
              max_bytes: int = DEFAULT_BYTES) -> BackupPlan:
    entries = []
    size = files = 0
    for source in sources:
        for path in walk_source(source):
            st = path.lstat()
            if not (stat.S_ISREG(st.st_mode) or stat.S_ISDIR(st.st_mode)):
                raise ValueError("Origen cambió o contiene tipos no permitidos.")
            arc = f"files/{path.relative_to(source.parent).as_posix()}"
            safe_parts(arc)
            entries.append(PlannedEntry(path, arc, fingerprint(st)))
            if stat.S_ISREG(st.st_mode):
                files += 1
                size += st.st_size
            if len(entries) > max_entries or size > max_bytes:
                raise ValueError("Presupuesto excedido. Reduce el alcance o ajusta los límites explícitamente.")
    return BackupPlan(entries, size, files)

def estimated_bytes(plan: BackupPlan) -> int:
    # Conservative planning allowance for TAR/PAX, padding and age framing;
    # not a guarantee of exact final size, nor a reservation against competing writes.
    tar_estimate = plan.bytes + 8192 * (len(plan.entries) + 1) + CHUNK
    return tar_estimate + tar_estimate // 100 + CHUNK

def write_archive(stream, profile: dict, sources: list[Path], plan: BackupPlan | None = None):
    """Stream archive directly to the encryption process, no plaintext tar."""
    payload = json.dumps(profile, ensure_ascii=False, indent=2).encode("utf-8")
    with tarfile.open(fileobj=stream, mode="w|") as archive:
        meta = tarfile.TarInfo("profile.json")
        meta.size, meta.mode = len(payload), 0o600
        archive.addfile(meta, io.BytesIO(payload))
        plan = plan if plan is not None else inventory(sources)
        for entry in plan.entries:
            path = entry.path
            if fingerprint(path.lstat()) != entry.fingerprint:
                raise ValueError("Un origen cambió desde la planificación.")
            info = archive.gettarinfo(str(path), arcname=entry.arcname)
            if not (info.isfile() or info.isdir()):
                raise ValueError("Tipo de entrada no permitido.")
            info.uid, info.gid, info.uname, info.gname = 0, 0, "", ""
            info.mode = 0o700 if info.isdir() else 0o600
            if info.isfile():
                flags = os.O_RDONLY | getattr(os, "O_NOFOLLOW", 0) | getattr(os, "O_NONBLOCK", 0)
                with os.fdopen(os.open(path, flags), "rb") as src:
                    if fingerprint(os.fstat(src.fileno())) != entry.fingerprint:
                        raise ValueError("Un archivo cambió antes de la lectura.")
                    archive.addfile(info, src)
                    if fingerprint(os.fstat(src.fileno())) != entry.fingerprint:
                        raise ValueError("Un archivo cambió durante la lectura.")
            else:
                archive.addfile(info)
        # Best-effort change detection, not an atomic filesystem snapshot.
        for entry in plan.entries:
            if fingerprint(entry.path.lstat()) != entry.fingerprint:
                raise ValueError("Los orígenes cambiaron durante el respaldo; no se publicará.")

def safe_parts(name: str) -> tuple[str, ...]:
    p = PurePosixPath(name)
    if p.is_absolute() or not p.parts or any(part in (".", "..") for part in p.parts):
        raise ValueError("Ruta insegura en el archivo.")
    if "\\" in name or any(ord(c) < 32 for c in name):
        raise ValueError("Ruta insegura en el archivo.")
    if p.parts != ("profile.json",) and (p.parts[0] != "files" or len(p.parts) < 2):
        raise ValueError("Entrada fuera del formato de la bóveda.")
    return p.parts

def consume_archive(stream, target: Path | None = None, max_entries: int = DEFAULT_ENTRIES + 1,
                    max_bytes: int = DEFAULT_BYTES + 65536) -> tuple[int, int]:
    """Consume every byte; if restoring, permit only regular files/dirs."""
    files = total = 0
    seen = set()
    profile_found = False
    with tarfile.open(fileobj=stream, mode="r|") as archive:
        for member in archive:
            parts = safe_parts(member.name)
            if parts in seen:
                raise ValueError("Entrada duplicada en la bóveda.")
            seen.add(parts)
            if len(seen) > max_entries or total + member.size > max_bytes or member.size < 0:
                raise ValueError("Límite de restauración/verificación superado.")
            if not (member.isfile() or member.isdir()):
                raise ValueError("No se aceptan enlaces ni archivos especiales.")
            if parts == ("profile.json",):
                if not member.isfile() or not 0 < member.size <= 65536:
                    raise ValueError("Perfil inválido.")
                profile_found = True
            dest = target.joinpath(*parts) if target else None
            if member.isdir():
                if dest:
                    dest.mkdir(mode=0o700, parents=True, exist_ok=True)
                continue
            src = archive.extractfile(member)
            if src is None:
                raise ValueError("No se pudo leer un archivo.")
            if parts == ("profile.json",):
                raw = src.read()
                profile = json.loads(raw)
                if not isinstance(profile, dict) or profile.get("schema_version") not in (1, 2):
                    raise ValueError("Versión de perfil no soportada.")
                if not isinstance(profile.get("current_email"), str) or "@" not in profile["current_email"]:
                    raise ValueError("Perfil sin correo válido.")
                src = io.BytesIO(raw)
            if dest:
                require_space(target, member.size)
                dest.parent.mkdir(mode=0o700, parents=True, exist_ok=True)
                with dest.open("xb") as out:
                    shutil.copyfileobj(src, out, length=1024 * 1024)
                os.chmod(dest, 0o600)
            else:
                while src.read(1024 * 1024):
                    pass
            files += 1
            total += member.size
    if not profile_found:
        raise ValueError("Falta profile.json.")
    # tarfile can stop at its end marker before age has authenticated EOF.
    while stream.read(1024 * 1024):
        pass
    return files, total

def decrypt_and_check(age: str, archive: Path, dest: Path | None = None,
                      max_entries: int = DEFAULT_ENTRIES, max_bytes: int = DEFAULT_BYTES):
    proc = subprocess.Popen([age, "-d", str(archive)], stdout=subprocess.PIPE)
    try:
        result = consume_archive(proc.stdout, dest, max_entries + 1, max_bytes + 65536)
        proc.stdout.close()
        if proc.wait() != 0:
            raise RuntimeError("No se pudo autenticar el archivo. Revisa tu frase maestra.")
        return result
    except BaseException:
        proc.stdout.close()
        if proc.poll() is None:
            proc.terminate()
        proc.wait()
        raise

def digest(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for block in iter(lambda: f.read(CHUNK), b""):
            h.update(block)
    return h.hexdigest()

def checksum_path(path: Path) -> Path:
    return path.with_name(path.name + ".sha256")

def read_checksum(path: Path) -> str | None:
    sidecar = checksum_path(path)
    if sidecar.is_symlink():
        raise ValueError("Checksum no confiable: enlace simbólico.")
    if not sidecar.exists():
        return None
    with sidecar.open("rb") as f:
        raw = f.read(66)
    if len(raw) != 65 or raw[-1:] != b"\n":
        raise ValueError("Checksum inválido.")
    txt = raw[:-1].decode("ascii")
    if any(c not in "0123456789abcdef" for c in txt):
        raise ValueError("Checksum inválido.")
    return txt

def write_checksum(path: Path, value: str):
    # The sidecar hashes ciphertext, not plaintext or credentials.
    sidecar = checksum_path(path)
    created = False
    try:
        with sidecar.open("xb") as f:
            created = True
            f.write((value + "\n").encode("ascii"))
            f.flush()
            os.fsync(f.fileno())
    except BaseException:
        if created:
            sidecar.unlink(missing_ok=True)
        raise

def check_checksum(path: Path) -> str:
    expected = read_checksum(path)
    if expected is None:
        return "missing"
    return "match" if digest(path) == expected else "mismatch"

def checked_checksum(path: Path):
    if check_checksum(path) == "mismatch":
        raise RuntimeError("Checksum de cifrado no coincide. Conserva el archivo y utiliza otra copia.")

def copy_ciphertext(source: Path, destination: Path, expected: str | None = None) -> Path:
    """Exclusive, independently re-read backup. No overwrites, even on exFAT/FAT."""
    before = fingerprint(source.stat())
    require_space(destination.parent, before[3])
    if destination.exists() or destination.is_symlink() or checksum_path(destination).exists():
        raise FileExistsError("El destino ya existe; no se sobrescribe.")
    created = False
    h = hashlib.sha256()
    try:
        with source.open("rb") as src, destination.open("xb") as out:
            created = True
            if fingerprint(os.fstat(src.fileno())) != before:
                raise RuntimeError("La copia de origen cambió.")
            for block in iter(lambda: src.read(CHUNK), b""):
                out.write(block)
                h.update(block)
            if fingerprint(os.fstat(src.fileno())) != before:
                raise RuntimeError("La copia de origen cambió durante el transporte.")
            out.flush()
            os.fsync(out.fileno())
        observed = h.hexdigest()
        if expected is not None and expected != observed:
            raise RuntimeError("La copia no corresponde al origen verificado.")
        if digest(destination) != observed:
            raise RuntimeError("La relectura de la réplica no coincide.")
        write_checksum(destination, observed)
        if not directory_sync(destination.parent):
            print("Aviso: el medio no confirmó sincronización del directorio.", file=sys.stderr)
        return destination
    except BaseException:
        if created:
            destination.unlink(missing_ok=True)
        raise

def show_plan(plan: BackupPlan, root: Path):
    print(f"Archivos: {plan.files} | Entradas: {len(plan.entries)} | Bytes: {plan.bytes}")
    print(f"Espacio estimado (con margen TAR/age): {estimated_bytes(plan)} bytes")
    print(f"Espacio libre del destino: {shutil.disk_usage(root).free} bytes")
    print("La estimación no garantiza espacio ni consistencia si los orígenes cambian.")

def plan_command(args):
    root = private_root()
    plan = inventory(input_sources(args.source, root), args.max_entries, args.max_bytes)
    show_plan(plan, root)
    require_space(root, estimated_bytes(plan))
    print("Plan permitido. No se leyeron contenidos ni se creó un respaldo.")

def create(args):
    root = private_root()
    age = require_age()
    sources = input_sources(args.source, root)
    plan = inventory(sources, args.max_entries, args.max_bytes)
    show_plan(plan, root)
    require_space(root, estimated_bytes(plan))
    if input("Para crear un respaldo nuevo, escribe CREAR: ") != "CREAR":
        print("Cancelado. No se creó ningún respaldo.")
        return
    print("Registro privado. No introduzcas contraseñas ni códigos en estos campos.")
    # Email values never enter arguments, environment, log or an intermediate file.
    primary = getpass.getpass("Correo actual: ").strip()
    legacy = getpass.getpass("Correo anterior (opcional): ").strip()
    if "@" not in primary or (legacy and "@" not in legacy):
        raise ValueError("Introduce direcciones de correo válidas.")
    profile = {
        "schema_version": VERSION,
        "created_at_utc": dt.datetime.now(dt.timezone.utc).isoformat(),
        "current_email": primary,
        "legacy_email": legacy or None,
        "purpose": "preservacion_personal_y_recuperacion",
    }
    dest = root / f"vault-{timestamp()}-{uuid.uuid4().hex[:8]}.tar.age"
    fd, tempname = tempfile.mkstemp(prefix=".pending-", suffix=".age", dir=root)
    temp = Path(tempname)
    proc = None
    try:
        print("Cifrado local: age pedirá tu frase maestra. Guárdala fuera del teléfono.")
        with os.fdopen(fd, "wb") as ciphertext:
            proc = subprocess.Popen([age, "-p"], stdin=subprocess.PIPE, stdout=ciphertext)
            try:
                write_archive(proc.stdin, profile, sources, plan)
                proc.stdin.close()
                if proc.wait() != 0:
                    raise RuntimeError("No se completó el cifrado.")
                ciphertext.flush()
                os.fsync(ciphertext.fileno())
            except BaseException:
                try:
                    proc.stdin.close()
                except (BrokenPipeError, OSError):
                    pass
                if proc.poll() is None:
                    proc.terminate()
                proc.wait()
                raise
        print("Verificación: vuelve a introducir la misma frase maestra.")
        n, _ = decrypt_and_check(age, temp, max_entries=args.max_entries, max_bytes=args.max_bytes)
        # Link with exclusive final filename rather than overwriting a vault.
        os.link(temp, dest)
        temp.unlink()
        try:
            write_checksum(dest, digest(dest))
        except OSError:
            print("Aviso: quedó el archivo autenticado, pero no se pudo guardar el checksum.", file=sys.stderr)
        if not directory_sync(root):
            print("Aviso: el sistema no confirmó sincronización del directorio.", file=sys.stderr)
        print(f"Bóveda cifrada verificada: {dest}")
        print(f"Archivos incluidos (incluido el registro de cuenta): {n}")
        print("Los documentos originales no se modificaron ni borraron.")
    finally:
        temp.unlink(missing_ok=True)

def archive_arg(value: str) -> Path:
    raw = Path(value).expanduser()
    if raw.is_symlink():
        raise ValueError("No se permiten archivos cifrados que sean enlaces simbólicos.")
    path = raw.resolve(strict=True)
    if not path.is_file() or not path.name.endswith(".tar.age"):
        raise ValueError("Selecciona un archivo .tar.age de la bóveda.")
    return path

def verify(args):
    age = require_age()
    path = archive_arg(args.archive)
    checked_checksum(path)
    n, total = decrypt_and_check(age, path, max_entries=args.max_entries, max_bytes=args.max_bytes)
    print(f"Integridad y formato verificados: {n} archivos, {total} bytes de contenido.")

def restore(args):
    root = private_root()
    age = require_age()
    archive = archive_arg(args.archive)
    checked_checksum(archive)
    print("La restauración crea copias descifradas en la carpeta privada de Termux.")
    print("Quedarán en texto claro hasta que tú las gestiones.")
    if input("Escribe RESTAURAR para continuar: ") != "RESTAURAR":
        print("Cancelado.")
        return
    tmp = Path(tempfile.mkdtemp(prefix=".restore-", dir=root))
    try:
        n, _ = decrypt_and_check(age, archive, tmp, args.max_entries, args.max_bytes)
        dest = root / f"restored-{timestamp()}-{uuid.uuid4().hex[:8]}"
        if dest.exists():
            raise RuntimeError("El destino ya existe.")
        tmp.rename(dest)
        print(f"Restauración verificada: {dest} ({n} archivos).")
    finally:
        if tmp.exists():
            shutil.rmtree(tmp)

def replicate(args):
    age = require_age()
    source = archive_arg(args.archive)
    folder = Path(args.destination).expanduser().resolve(strict=True)
    if not folder.is_dir() or folder == source.parent:
        raise ValueError("Selecciona otro directorio existente, idealmente otro medio físico.")
    destination = folder / source.name
    if destination.exists() or checksum_path(destination).exists():
        raise FileExistsError("Ya existe ese nombre en el destino.")
    require_space(folder, source.stat().st_size)
    same_device = source.stat().st_dev == folder.stat().st_dev
    print(f"Se escribirá exclusivamente una copia CIFRADA en: {folder}")
    print("No se sobrescriben archivos ni se autoriza acceso adicional.")
    if same_device:
        print("ADVERTENCIA: mismo dispositivo lógico; no cuenta como redundancia física.")
    else:
        print("Dispositivo lógico distinto; confirma que sea un medio físico independiente.")
    if input("Para iniciar, escribe REPLICAR (cualquier otra entrada cancela): ") != "REPLICAR":
        print("Cancelado. No se escribió nada en el destino.")
        return
    checked_checksum(source)
    original_hash = digest(source)
    decrypt_and_check(age, source, max_entries=args.max_entries, max_bytes=args.max_bytes)
    copy_ciphertext(source, destination, original_hash)
    print("Réplica cifrada re-leída, SHA-256 coincidente y origen autenticado.")
    print("La copia no sustituye una prueba de restauración ni una frase maestra accesible.")

def audit(args):
    folder = Path(args.directory).expanduser().resolve(strict=True) if args.directory else private_root()
    if not folder.is_dir():
        raise ValueError("Directorio inválido.")
    counts = {"match": 0, "mismatch": 0, "missing": 0, "unreadable": 0}
    for path in folder.glob("vault-*.tar.age"):
        try:
            status = check_checksum(path) if path.is_file() and not path.is_symlink() else "unreadable"
        except (ValueError, OSError):
            status = "unreadable"
        counts[status] += 1
        if not args.json:
            print(path.name, status)
    result = {"schema_version": "1.0", "archive_count": sum(counts.values()),
              "checksum_status": counts, "authenticated_in_this_audit": False}
    print(json.dumps(result, ensure_ascii=False))
    if not args.json:
        print("La auditoría de checksum no autentica el archivo ni abre su contenido.")

def doctor(args):
    root = private_root()
    print(f"Python: {sys.version.split()[0]}")
    print(f"age disponible: {'sí' if shutil.which('age') else 'no'}")
    print(f"Espacio libre: {shutil.disk_usage(root).free} bytes")
    print("No comprueba el acceso USB/SAF ni la frase maestra.")

def limits(p):
    p.add_argument("--max-entries", type=budget, default=DEFAULT_ENTRIES)
    p.add_argument("--max-bytes", type=budget, default=DEFAULT_BYTES)

def main():
    os.umask(0o077)
    parser = argparse.ArgumentParser(description="BlackMamba Vault: respaldos locales cifrados con age")
    sub = parser.add_subparsers(dest="action", required=True)
    sub.add_parser("doctor", help="Diagnóstico local sin credenciales").set_defaults(run=doctor)
    p = sub.add_parser("plan", help="Planifica por metadatos sin leer contenido")
    p.add_argument("--source", action="append", default=[], help="Archivo/carpeta propia; repetible")
    limits(p)
    p.set_defaults(run=plan_command)
    p = sub.add_parser("create", help="Crea una nueva bóveda cifrada, sin sobrescribir anteriores")
    p.add_argument("--source", action="append", default=[], help="Archivo/carpeta propia autorizada; repetible")
    limits(p)
    p.set_defaults(run=create)
    p = sub.add_parser("list", help="Lista archivos cifrados; no descifra")
    p.set_defaults(run=lambda args: [print(x) for x in sorted(private_root().glob("vault-*.tar.age"))])
    p = sub.add_parser("verify", help="Verifica la integridad completa")
    p.add_argument("archive")
    limits(p)
    p.set_defaults(run=verify)
    p = sub.add_parser("restore", help="Restaura localmente a una ubicación nueva")
    p.add_argument("archive")
    limits(p)
    p.set_defaults(run=restore)
    p = sub.add_parser("replicate", help="Replica solo el archivo cifrado, sin sobrescribir")
    p.add_argument("archive")
    p.add_argument("--destination", required=True, help="Directorio existente elegido por el propietario")
    limits(p)
    p.set_defaults(run=replicate)
    p = sub.add_parser("audit", help="Audita copias por checksum; no descifra")
    p.add_argument("--directory", help="Directorio existente; por defecto bóveda local")
    p.add_argument("--json", action="store_true", help="Solo conteos, sin nombres ni rutas")
    p.set_defaults(run=audit)
    args = parser.parse_args()
    try:
        args.run(args)
    except (ValueError, OSError, RuntimeError, tarfile.TarError) as exc:
        print(f"Error: {exc}", file=sys.stderr)
        return 1
    except KeyboardInterrupt:
        print("\nCancelado.", file=sys.stderr)
        return 130
    except EOFError:
        print("\nCancelado: falta confirmación interactiva.", file=sys.stderr)
        return 1
    return 0

if __name__ == "__main__":
    raise SystemExit(main())

