from pathlib import Path
from subprocess import run

PATHS = ("extension/", "test/package", "test/harness.cjs")
NODE = True
WORKLOAD = "Open Bubo settings in a fresh profile, including Node and Chromium startup"
SCENE = "Extension settings at 360 × 540"
DRIVER = Path(__file__).resolve().parent / "scenes" / "popup.cjs"


def install():
    pass


def prepare(root):
    for task in (["install", "--frozen-lockfile"], ["build"]):
        run(["npm", "exec", "--yes", "--package=pnpm@10.33.0", "--", "pnpm", *task],
            cwd=root / "extension", check=True)
    run(["npm", "ci", "--no-audit", "--no-fund"], cwd=root / "test", check=True)
    run(["node", "node_modules/playwright-core/cli.js", "install", "chromium", "--no-shell"],
        cwd=root / "test", check=True)
    return ["node", str(DRIVER)]


def capture(root):
    path = root / "settings.png"
    run(["node", str(DRIVER), str(path)], cwd=root, check=True, timeout=60)
    return path
