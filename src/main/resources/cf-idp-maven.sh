# Explicit OpenShell compatibility wrapper for the upstream Maven plugin.
set -eu
tack_registry_dir=$(mktemp -d /sandbox/.tack-registry.XXXXXX) || exit 1
tack_registry_pid=
trap 'if test -n "$tack_registry_pid"; then kill "$tack_registry_pid" 2>/dev/null || :; fi
      rm -rf -- "$tack_registry_dir"' EXIT
python3 - "$tack_registry_dir/port" "$registry_host" "$registry_artifact" <<'TACK_REGISTRY_PROXY' &
import http.server
import pathlib
import re
import subprocess
import sys

port_file, host, artifact = sys.argv[1:]
allowed_path = re.compile(re.escape(artifact) + r"/versions/[0-9a-f]{40}/content")

class RegistryRead(http.server.BaseHTTPRequestHandler):
    def do_GET(self):
        if not allowed_path.fullmatch(self.path):
            self.send_error(403)
            return
        result = subprocess.run(
            ["/usr/bin/curl", "-q", "--proto", "=https", "--fail", "--silent",
             "--show-error", "--max-time", "20", "--max-filesize", "1048576",
             "https://" + host + self.path],
            capture_output=True, check=False,
        )
        if result.returncode:
            self.send_error(502, "Published contract could not be retrieved")
            return
        self.send_response(200)
        self.send_header("Content-Type", "application/octet-stream")
        self.send_header("Content-Length", str(len(result.stdout)))
        self.end_headers()
        self.wfile.write(result.stdout)

    def log_message(self, *_):
        pass

with http.server.HTTPServer(("127.0.0.1", 0), RegistryRead) as server:
    output = pathlib.Path(port_file)
    temporary = output.with_suffix(".tmp")
    temporary.write_text(str(server.server_port), encoding="ascii")
    temporary.replace(output)
    server.serve_forever()
TACK_REGISTRY_PROXY
tack_registry_pid=$!
for tack_attempt in 1 2 3 4 5; do
    if test -s "$tack_registry_dir/port"; then break; fi
    sleep 1
done
test -s "$tack_registry_dir/port" || { echo "Contract registry relay did not start" >&2; exit 1; }
tack_registry_port=$(cat "$tack_registry_dir/port")
export MAVEN_ARGS="${MAVEN_ARGS:-} -Dschema.registry.api.url=http://127.0.0.1:$tack_registry_port/apis/registry/v3"
mvn "$@"
