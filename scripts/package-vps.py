"""Package a clean Linux deployment bundle using a fixed source allowlist."""
import re
from pathlib import Path
from zipfile import ZipFile, ZIP_DEFLATED

root = Path(__file__).resolve().parents[1]
paths = [
    ".env.example", "README.md", "docker-compose.yml", "docker-compose.test.yml",
    "backend/Dockerfile", "backend/.dockerignore", "backend/package.json",
    "backend/package-lock.json", "backend/tsconfig.json", "backend/openapi.json",
    "backend/README.md", "deploy/cloudflare.py", "deploy/nginx/default.conf.template",
]
for pattern in ("backend/src/*.ts", "backend/test/*.cjs", "backend/migrations/*.sql",
                "deploy/**/*.sh", "docs/*.md", "docs/BeVietnamPro-OFL.txt"):
    paths.extend(p.relative_to(root).as_posix() for p in root.glob(pattern))

output = root / "build" / "HomeWatch-VPS.zip"
output.parent.mkdir(exist_ok=True)
entries = {}
for name in sorted(set(paths)):
    path = root / name
    if path.resolve() != path or not path.is_file():
        raise SystemExit(f"Invalid path {name}")
    data = path.read_bytes().replace(b"\r\n", b"\n")
    if re.search(rb"-----BEGIN (?:RSA |EC |OPENSSH )?PRIVATE KEY-----|\x22private_key\x22\s*:", data):
        raise SystemExit(f"Credential detected in {name}")
    if name == ".env.example" and re.search(rb"^(?:.*PASSWORD|.*SECRET|FIREBASE_.*|DOMAIN|PUBLIC_IPV4)=.+", data, re.M):
        raise SystemExit("Remove environment-specific values from .env.example")
    entries[name] = data
with ZipFile(output, "w", compression=ZIP_DEFLATED) as archive:
    for name, data in entries.items():
        archive.writestr(name, data)
with ZipFile(output) as archive:
    if archive.testzip() or set(archive.namelist()) != set(entries):
        raise SystemExit("Archive verification failed")
print(f"{output} ({len(entries)} files)")
