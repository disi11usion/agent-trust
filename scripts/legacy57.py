"""Build the last reviewed v57 issuer, without adding any legacy write mode to the new platform."""
import subprocess

from restart_server import backend


INTERNAL = "dc7bff0ffe3c7d978fe09d917f902e800edcfda8"


def internal():
    return baseline(INTERNAL)


def baseline(revision="e59ae3979b7adec8103edcd648885166aa2858db"):
    folder = backend/"target"/revision
    result = folder/"backend/target/agent-trust-0.1.0-SNAPSHOT.jar"
    if not result.is_file():
        folder.mkdir(parents=True, exist_ok=True)
        archive = subprocess.check_output(["git","archive",revision,"backend"], cwd=backend.parent)
        subprocess.run(["tar","-x","-C",folder], input=archive, check=True)
        subprocess.run(["./mvnw","--batch-mode","--no-transfer-progress","-DskipTests","package"],
                       cwd=folder/"backend",check=True)
    return result
