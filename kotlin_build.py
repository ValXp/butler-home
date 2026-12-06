"""Compile Kotlin and any Java resources or fixtures with the local toolchain."""
import os
from pathlib import Path
import shutil
import subprocess


def compile_sources(sources, classes, classpath):
    sources = sorted(map(Path, sources))
    java = [source for source in sources if source.suffix == ".java"]
    kotlin = [source for source in sources if source.suffix == ".kt"]
    runtime = []
    if kotlin:
        compiler = shutil.which("kotlinc")
        if not compiler:
            raise SystemExit("Install the Kotlin CLI compiler and put kotlinc on PATH")
        stdlib = Path(compiler).resolve().parents[1] / "lib/kotlin-stdlib.jar"
        if not stdlib.is_file():
            raise SystemExit("Cannot find kotlin-stdlib.jar in the Kotlin compiler distribution")
        dependencies = os.pathsep.join(map(str, classpath))
        subprocess.run([
            compiler, "-jvm-target", "11", "-classpath", dependencies,
            "-d", str(classes), *map(str, kotlin + java),
        ], check=True)
        runtime.append(stdlib)
    if java:
        dependencies = os.pathsep.join(map(str, [classes, *classpath, *runtime]))
        subprocess.run([
            "javac", "-encoding", "UTF-8", "-source", "11", "-target", "11",
            "-classpath", dependencies, "-d", str(classes), *map(str, java),
        ], check=True)
    return runtime
