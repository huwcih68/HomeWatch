"""Create an Nginx geo include from Cloudflare's published address ranges."""
from ipaddress import ip_network
from pathlib import Path
import sys
import json
from urllib.request import urlopen

dest = Path(sys.argv[1]) / "cloudflare.conf"
lines = []
with urlopen("https://api.cloudflare.com/client/v4/ips", timeout=15) as stream:
    response = json.load(stream)
if not response["success"]:
    raise SystemExit("Cloudflare IP lookup failed")
for version in (4, 6):
    networks = [ip_network(line) for line in response["result"][f"ipv{version}_cidrs"]]
    if not networks or any(n.version != version or not n.is_global or n.prefixlen < 8 for n in networks):
        raise SystemExit("Unexpected Cloudflare network list")
    lines.extend(f"{n} 1;\n" for n in networks)
temp = dest.with_suffix(".tmp")
temp.write_text("".join(lines), encoding="ascii", newline="\n")
temp.replace(dest)
