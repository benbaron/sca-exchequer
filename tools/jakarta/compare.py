"""Run the synthetic quarter against a clean, pinned Jakarta tree with JDK 21."""
import argparse
from pathlib import Path
import xml.etree.ElementTree as ET
import shutil
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[2]
REVISION = "736c9150cb6b357fe020a3a644c9db0825e9e039"


def compare(repository, revision, maven_options):
    """Build the reference, extract only Jakarta build sources, then run the comparison."""
    commit = subprocess.check_output(
        ["git", "-C", repository, "rev-parse", "--verify", "--end-of-options", revision + "^{commit}"],
        text=True,
    ).strip()
    print("Jakarta revision", commit, flush=True)
    with tempfile.TemporaryDirectory(prefix="sca-quarter-") as location:
        workspace = Path(location)
        classes = workspace / "reference"
        sources = sorted((ROOT / "src/main/java").rglob("*.java"))
        subprocess.run(["javac", "--release", "21", "-d", classes, *sources], check=True)
        shutil.copytree(ROOT / "src/main/resources", classes, dirs_exist_ok=True)
        fixture = workspace / "quarter-input.txt"
        shutil.copyfile(ROOT / "examples/report.txt", fixture)
        with (workspace / "quarter-reference.txt").open("w") as results:
            subprocess.run(["java", "-cp", classes, "org.sca.exchequer.ExchequerCli",
                            "report", fixture], stdout=results, check=True)
        archive = workspace / "jakarta.tar"
        subprocess.run(["git", "-C", repository, "archive", "-o", archive,
                        commit, "pom.xml", "src", "vendor"], check=True)
        subprocess.run(["tar", "-xf", archive], cwd=workspace, check=True)
        destination = workspace / "src/test/java/org/nonprofitbookkeeping/service"
        shutil.copyfile(Path(__file__).with_name("ExchequerQuarterTest.java"),
                        destination / "ExchequerQuarterTest.java")
        subprocess.run(["mvn", "-B", "-ntp", *maven_options,
                        "-Dtest=ExchequerQuarterTest", "test"], cwd=workspace, check=True)
        report = workspace / "target/surefire-reports/TEST-org.nonprofitbookkeeping.service.ExchequerQuarterTest.xml"
        if not report.exists() or ET.parse(report).getroot().get("skipped") != "0":
            raise RuntimeError("Comparison test did not run")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("repository", type=Path, help="Trusted local sca-jakarta-h2 Git repository")
    parser.add_argument("--revision", default=REVISION, help="Trusted Jakarta revision to test")
    arguments, options = parser.parse_known_args()
    compare(arguments.repository.resolve(), arguments.revision, options)
