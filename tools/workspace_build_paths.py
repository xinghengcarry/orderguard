"""Fresh, workspace-contained build outputs without removing earlier evidence."""
from pathlib import Path
import shutil
import tempfile


def contained(path, root):
    target, boundary = Path(path).resolve(), Path(root).resolve()
    if target == boundary or not target.is_relative_to(boundary):
        raise ValueError("Build output must stay inside its workspace directory: " + str(target))
    return target


def new_output(project):
    build = Path(project).resolve() / "build"
    parent = contained(build / "workspace-build", build)
    parent.mkdir(parents=True, exist_ok=True)
    return contained(tempfile.mkdtemp(prefix="run-", dir=parent), parent)


def publish_harness_classes(project, classes, output):
    """Publish a complete new tree and preserve an earlier tree as evidence."""
    build = Path(project).resolve() / "build"
    source = contained(classes, build)
    destination = contained(build / "classes/java/main", build)
    staged = contained(Path(output) / "harness-classes", build)
    previous = contained(Path(output) / "previous-harness-classes", build)
    shutil.copytree(source, staged)
    destination.parent.mkdir(parents=True, exist_ok=True)
    if destination.exists():
        destination.rename(previous)
    try:
        staged.rename(destination)
    except Exception:
        if previous.exists() and not destination.exists():
            previous.rename(destination)
        raise
    return destination
