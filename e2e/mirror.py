"""Stands in for a release that does not exist yet: python3 e2e/mirror.py PORT

/download has blade-cli.jar from this checkout and sends on for Java and Node.
/maven2 has dev.bladejava from this checkout and sends on to Maven Central.
Use it with BLADE_DOWNLOAD=http://HOST:PORT/download and BLADE_MIRROR=http://HOST:PORT/maven2.
"""
import hashlib
import http.server
import os
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
CACHE = ROOT / "e2e" / "cache"  # optional: archives put here are not downloaded again
MAVEN = os.environ.get("MAVEN", "https://repo1.maven.org/maven2")  # or a mirror that is nearer
VERSION = re.search(r"<version>(.*)</version>", (ROOT / "pom.xml").read_text()).group(1)
LIBRARY = f"/maven2/dev/bladejava/blade/{VERSION}/blade-{VERSION}"
PARENT = f"/maven2/dev/bladejava/blade-parent/{VERSION}/blade-parent-{VERSION}"
FILES = {
    "/download/blade-cli.jar": ROOT / "blade-cli/target/blade-cli.jar",
    LIBRARY + ".jar": ROOT / f"blade/target/blade-{VERSION}.jar",
    LIBRARY + ".pom": ROOT / "blade/pom.xml",
    PARENT + ".pom": ROOT / "pom.xml",
}


class Mirror(http.server.BaseHTTPRequestHandler):
    def do_GET(self):
        name = self.path.rsplit("/", 1)[-1]
        if self.path.endswith(".sha1") and (of := FILES.get(self.path[:-5])):
            return self.answer(hashlib.sha1(of.read_bytes()).hexdigest().encode())
        file = FILES.get(self.path, CACHE / name)
        if file.is_file():
            self.send_response(200)
            self.send_header("Content-Length", str(file.stat().st_size))
            self.end_headers()
            if self.command == "GET":
                with file.open("rb") as source:
                    while block := source.read(1 << 20):
                        self.wfile.write(block)
            return
        if self.path.startswith("/maven2/dev/bladejava/"):
            return self.send_error(404)
        if self.path.startswith("/maven2/"):
            to = MAVEN + self.path.removeprefix("/maven2")
        elif name.startswith("OpenJDK27U"):
            to = "https://github.com/adoptium/temurin27-binaries/releases/download/jdk-27.0.1.1%2B4/" + name
        elif match := re.match(r"node-(v[\d.]+)-", name):
            to = f"https://nodejs.org/dist/{match[1]}/{name}"
        else:
            return self.send_error(404)
        self.send_response(302)
        self.send_header("Location", to)
        self.send_header("Content-Length", "0")
        self.end_headers()

    do_HEAD = do_GET

    def answer(self, content):
        self.send_response(200)
        self.send_header("Content-Length", str(len(content)))
        self.end_headers()
        self.wfile.write(content)

    def log_message(self, *_):
        pass


http.server.ThreadingHTTPServer(("", int(sys.argv[1])), Mirror).serve_forever()
