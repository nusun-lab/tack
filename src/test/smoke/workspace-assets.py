"""Check the packaged Workspace assets and cache policy on loopback."""

import os
from pathlib import Path
import subprocess
import tempfile
import time
from urllib.request import urlopen


def check_workspace(port):
    # A previous release served /profiler.js as immutable for 24 hours.
    # Each page must load the current bundle without reusing that cached script.
    resources = Path("src/main/resources/META-INF/resources")
    pages = [resources / "workspace.html", *sorted((resources / "workspace").glob("*.html"))]
    assets = resources / "workspace/assets"
    for file in [*pages, *sorted(assets.glob("*.js")), *sorted(assets.glob("*.css"))]:
        path = file.relative_to(resources)
        with urlopen(f"http://127.0.0.1:{port}/{path}", timeout=3) as response:
            assert response.headers.get("Cache-Control") == "no-store", path
            assert response.read() == file.read_bytes(), path
    for page in pages[1:]:
        html = page.read_text()
        assert 'src="/workspace/assets/profiler.js"' in html, page
        assert 'href="/workspace/assets/profiler.css"' in html, page
        assert 0 <= html.find('id="pf-metrics"') < html.find('id="pf-inventory"'), page


def check(port, token):
    jar = Path("target/quarkus-app/quarkus-run.jar").resolve(strict=True)
    with tempfile.TemporaryDirectory() as tmp, tempfile.TemporaryFile() as log:
        env = dict(
            PATH=os.environ["PATH"], HOME=tmp,
            QUARKUS_HTTP_HOST="127.0.0.1", QUARKUS_HTTP_PORT=str(port),
            KAFKA_BOOTSTRAP_SERVERS="127.0.0.1:1", LLM_KAFKA_PROVISION_TOPICS="false",
            LLM_WORKER_ENABLED="false", AGENT_RUN_SCHEDULED_CONSUMER_ENABLED="false",
        )
        if token is not None:
            env["TACK_WORKSPACE_WRITE_TOKEN"] = token
        proc = subprocess.Popen(["java", "-jar", jar], cwd=tmp, env=env,
                                stdout=log, stderr=subprocess.STDOUT)
        try:
            for _ in range(100):
                if proc.poll() is not None:
                    break
                try:
                    with urlopen(f"http://127.0.0.1:{port}/workspace.html", timeout=2):
                        break
                except OSError:
                    time.sleep(0.3)
            else:
                raise RuntimeError("Workspace did not become ready")
            if proc.poll() is not None:
                log.seek(0)
                raise RuntimeError(log.read().decode(errors="replace")[-2000:])
            for path in ("view", "profile"):
                with urlopen(f"http://127.0.0.1:{port}/workspace/{path}", timeout=5) as response:
                    assert response.status == 200, path
            if token is None:
                check_workspace(port)
        finally:
            proc.terminate()
            try:
                proc.wait(timeout=10)
            except subprocess.TimeoutExpired:
                proc.kill()
                proc.wait()


if __name__ == "__main__":
    for index, token in enumerate((None, "", "   ", "local-smoke")):
        check(18597 + index, token)
    print("Workspace assets and caching passed. Reads passed with unset, empty, blank and configured tokens.")
