"""Run the packaged app against fixture questions and a local model stub."""

import json
import os
from pathlib import Path
import socket
import subprocess
from tempfile import TemporaryDirectory
from contextlib import contextmanager
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from threading import Thread
import time
from urllib.error import HTTPError, URLError
from urllib.request import Request, urlopen

ROOT = Path(__file__).resolve().parents[1]
JAR = ROOT / "target" / "after-sales-rag-0.1.0.jar"


def exchange(base, path, body=None):
    options = {}
    if body is not None:
        options = {"data": json.dumps(body).encode(), "headers": {"Content-Type": "application/json"}}
    with urlopen(Request(base + path, **options), timeout=10) as response:
        return response.read()


def ask(base, site, date, question):
    return json.loads(exchange(base, "/api/ask", {"site": site, "orderDate": date, "question": question}))


@contextmanager
def app(model_url=None, data_file=None):
    with socket.socket() as listener:
        listener.bind(("127.0.0.1", 0))
        port = listener.getsockname()[1]
    env = os.environ.copy()
    env.update(POLICY_MODEL_BASE_URL=model_url or "", POLICY_MODEL_NAME="stub" if model_url else "",
               POLICY_EMBEDDING_MODEL="stub-embed" if model_url else "",
               POLICY_DATA_FILE=str(data_file or ROOT / "target" / "smoke-policies.json"), POLICY_MODEL_API_KEY="")
    java_home = os.getenv("JAVA_HOME")
    java = str(Path(java_home) / "bin" / "java") if java_home else "java"
    flags = subprocess.CREATE_NO_WINDOW if os.name == "nt" else 0
    with (ROOT / "target" / "smoke-app.log").open("wb") as log:
        with subprocess.Popen([java, "-jar", str(JAR), "--server.port=" + str(port)],
                              env=env, stdout=log, stderr=subprocess.STDOUT, creationflags=flags) as process:
            try:
                base = "http://127.0.0.1:" + str(port)
                for _ in range(75):
                    if process.poll() is not None:
                        break
                    try:
                        exchange(base, "/api/sites")
                    except URLError:
                        time.sleep(0.4)
                    else:
                        break
                else:
                    raise RuntimeError("Server did not start. See target/smoke-app.log")
                if process.poll() is not None:
                    raise RuntimeError("Server exited. See target/smoke-app.log")
                yield base
            finally:
                if process.poll() is None:
                    process.terminate()
                    process.wait(timeout=10)


class ModelStub(BaseHTTPRequestHandler):
    def do_POST(self):
        request = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        if self.path == "/v1/embeddings":
            payload = {"data": [{"index": index, "embedding": [0, 1] if "破损" in item else [1, 0]}
                                for index, item in enumerate(request["input"])]}
        else:
            assert self.path == "/v1/chat/completions"
            question = json.loads(request["messages"][-1]["content"])["question"]["question"]
            citation = "made-up" if "假引用" in question else "uk-v2-return"
            answer = {"status": "ANSWERED", "answer": "普通退货期限为 30 天。", "citationIds": [citation]}
            payload = {"choices": [{"message": {"content": json.dumps(answer)}}]}
        data = json.dumps(payload).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def log_message(self, *_args):
        pass


def exercise_keyword_and_import(data_file):
    with app(data_file=data_file) as base:
        assert "售后政策助手" in exchange(base, "/").decode()
        for site, date, expected in [
            ("UK", "2026-06-30", "uk-v1-return"),
            ("UK", "2026-07-01", "uk-v2-return"),
            ("DE", "2026-07-01", "de-v2-return"),
        ]:
            result = ask(base, site, date, "多少天内可以退货？")
            assert result["status"] == "EVIDENCE_ONLY"
            assert [candidate["id"] for candidate in result["citations"]] == [expected]
        assert ask(base, "UK", "2026-07-01", "保价差价？")["reason"] == "NO_RELEVANT_CLAUSE"
        assert ask(base, "UK", "2027-01-01", "退货？")["reason"] == "NO_APPLICABLE_POLICY"
        try:
            ask(base, "FR", "2026-07-01", "退货？")
        except HTTPError as error:
            assert error.code == 400
        else:
            raise AssertionError("Unknown site was accepted")
        document = {"site": "CA", "version": "2026-v1", "source": "模拟导入", "validFrom": "2026-01-01",
                    "validUntil": "2027-01-01", "markdown": "## 退货\npage: 3\nkeywords: 退货,期限\n允许 21 天退货。"}
        assert json.loads(exchange(base, "/api/policies/import", document))["imported"] == 1
        assert ask(base, "CA", "2026-07-01", "退货期限")["citations"][0]["page"] == 3
        try:
            exchange(base, "/api/policies/import", {**document, "version": "overlap"})
        except HTTPError as error:
            assert error.code == 409
        else:
            raise AssertionError("Overlapping policy version was accepted")
    with app(data_file=data_file) as base:
        assert ask(base, "CA", "2026-07-01", "退货期限")["citations"][0]["id"] == "CA/2026-v1/01"


def exercise_model(data_file):
    with ThreadingHTTPServer(("127.0.0.1", 0), ModelStub) as provider:
        thread = Thread(target=provider.serve_forever, daemon=True)
        thread.start()
        try:
            with app("http://127.0.0.1:" + str(provider.server_port) + "/v1", data_file=data_file) as base:
                result = ask(base, "UK", "2026-07-01", "下单后几日内可把商品寄回？")
                assert result["status"] == "ANSWERED"
                assert result["citations"][0]["id"] == "uk-v2-return"
                rejected = ask(base, "UK", "2026-07-01", "退货期限？假引用")
                assert rejected["status"] == "EVIDENCE_ONLY"
                assert rejected["reason"] == "MODEL_FAILED_VALIDATION"
        finally:
            provider.shutdown()
            thread.join()


def main():
    if not JAR.is_file():
        raise SystemExit("Run mvn -DskipTests package first.")
    with TemporaryDirectory(dir=ROOT / "target") as folder:
        data_file = Path(folder) / "policies.json"
        exercise_keyword_and_import(data_file)
        exercise_model(data_file)
    print("13 checks passed (homepage, API, import, restart, semantic retrieval, citations).")


if __name__ == "__main__":
    main()
