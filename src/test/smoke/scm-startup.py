"""Check the packaged example in each SCM mode, offline, without credentials."""

import json
import os
from pathlib import Path
import subprocess
import tempfile
import time
from urllib.request import urlopen


def check(provider, port):
    jar = Path("target/quarkus-app/quarkus-run.jar").resolve(strict=True)
    # Start in an empty directory so a developer's .env cannot mask a missing setting.
    with tempfile.TemporaryDirectory() as tmp, tempfile.TemporaryFile() as log:
        env = dict(
            PATH=os.environ["PATH"], HOME=tmp, SOFTWARE_TEAM_SCM=provider,
            QUARKUS_HTTP_HOST="127.0.0.1", QUARKUS_HTTP_PORT=str(port),
            KAFKA_BOOTSTRAP_SERVERS="127.0.0.1:1", LLM_KAFKA_PROVISION_TOPICS="false",
            LLM_WORKER_ENABLED="false", AGENT_RUN_SCHEDULED_CONSUMER_ENABLED="false",
            LLM_MODEL_DEFAULT_OPENAI_API_KEY="test", LLM_MODEL_DEFAULT_OPENAI_MODEL="test",
            LLM_MODEL_DEFAULT_OPENAI_BASE_URL="http://127.0.0.1:1/v1",
            TACK_WORKSPACE_WRITE_TOKEN="test", SOFTWARE_TEAM_PLATFORM_DOMAIN="domain:default/test",
            SOFTWARE_TEAM_PLATFORM_DOCUMENTATION="component:default/guide",
            SOFTWARE_TEAM_APPLICATION_HOSTS="*.example.com",
            SOFTWARE_TEAM_SPECTRAL_RULES_URL="https://example.com/rules.yaml",
            SOFTWARE_TEAM_JAVA_EXECUTABLE="/usr/bin/java",
            SOFTWARE_TEAM_INTERNAL_REGISTRY="http://registry.example.com:8080/apis/registry/v3",
            SOFTWARE_TEAM_REGISTRY_ADDRESS="127.0.0.1",
        )
        for service in ("MATTERMOST", "KANEO", "DEVELOPER_HUB", "OPENSHIFT", provider.upper()):
            env[service + "_MCP_URL"] = "http://127.0.0.1:1"
        if provider == "gitea":
            env["GITEA_URL"] = "https://git.example.com"
            env["PERSONA_AVERY_IDENTITY_GITEA_HANDLE"] = "architect-test"
        for name in ("NOAH", "AVERY", "ETHAN", "MILES", "OWEN", "QUINN"):
            env[f"{name}_{provider.upper()}_TOKEN"] = "test"
            env[f"PERSONA_{name}_EMAIL"] = name.lower() + "@example.org"
            if provider == "github":
                env[name + "_GITHUB_HANDLE"] = name.lower()
        proc = subprocess.Popen(["java", "-jar", jar], cwd=tmp, env=env,
                                stdout=log, stderr=subprocess.STDOUT)
        try:
            for _ in range(100):
                if proc.poll() is not None:
                    break
                try:
                    with urlopen(f"http://127.0.0.1:{port}/workspace/view", timeout=2) as response:
                        view = json.load(response)
                except OSError:
                    time.sleep(0.3)
                    continue
                assert not view["agentRunProjections"]
                assert len(view["personas"]) == 6
                for persona in view["personas"]:
                    assert set(persona["identities"]) & {"github", "gitea"} == {provider}
                    if persona["id"] == "software-team/avery":
                        expected = "avery" if provider == "github" else "architect-test"
                        assert persona["identities"][provider]["handle"] == expected
                print(provider, "startup and identity selection passed")
                return
            log.seek(0)
            raise RuntimeError(log.read().decode(errors="replace")[-2000:])
        finally:
            proc.terminate()
            try:
                proc.wait(timeout=10)
            except subprocess.TimeoutExpired:
                proc.kill()
                proc.wait()


if __name__ == "__main__":
    check("gitea", 18597)
    check("github", 18598)
