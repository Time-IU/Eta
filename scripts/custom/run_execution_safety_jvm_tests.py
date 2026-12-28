#!/usr/bin/env python3
"""Run small offline Kotlin/JVM tests using cached compiler jars; never invokes Gradle.
Override KOTLIN_COMPILER_LIB and JAVA if the cache/JDK lives elsewhere.
"""
from pathlib import Path
import os
import subprocess
import tempfile

root = Path(__file__).resolve().parents[2]
lib_override = os.environ.get('KOTLIN_COMPILER_LIB')
libs = [Path(lib_override)] if lib_override else sorted(
    (Path.home() / '.gradle/wrapper/dists').glob('gradle-*-bin/*/gradle-*/lib'))
libs = [lib for lib in libs if list(lib.glob('kotlin-compiler-embeddable-*.jar'))]
if not libs:
    raise SystemExit('No cached Kotlin compiler; set KOTLIN_COMPILER_LIB. No network/Gradle fallback.')
lib = libs[-1]
stdlib = next(lib.glob('kotlin-stdlib-[0-9]*.jar'))
java = os.environ.get('JAVA', '/usr/lib/jvm/java-25-openjdk/bin/java')
base = root / 'app/src/main/kotlin/io/github/mangi/eta/agent/runtime'
sources = [base / name for name in (
    'CoalescingWorkQueue.kt', 'RenewingTaskWakeLock.kt', 'ExecutionLeaseRegistry.kt')]
sources += [root / 'scripts/custom/ExecutionSafetyJvmTest.kt']
# Optional pre-existing pure JVM tests; opt in with cached jars, never resolve dependencies online.
junit = os.environ.get('JUNIT_JAR')
hamcrest = os.environ.get('HAMCREST_JAR')
classpath = [str(stdlib)]
if junit:
    classpath += [junit] + ([hamcrest] if hamcrest else [])
    sources += [base / 'ExecutionStopQueue.kt']
    tests = root / 'app/src/test/kotlin/io/github/mangi/eta/agent/runtime'
    sources += [tests / 'ExecutionLeaseRegistryTest.kt', tests / 'ExecutionStopQueueTest.kt']
with tempfile.TemporaryDirectory(prefix='eta-execution-jvm-') as tmp:
    out = Path(tmp) / 'classes'
    common = ['nice', '-n', '15', java, '-Xmx256m', '-XX:ActiveProcessorCount=1']
    subprocess.run(common + ['-cp', str(lib / '*'), 'org.jetbrains.kotlin.cli.jvm.K2JVMCompiler',
        '-no-stdlib', '-no-reflect', '-classpath', ':'.join(classpath), '-d', str(out),
        *map(str, sources)], check=True, cwd=root)
    subprocess.run(common + ['-cp', f'{out}:{stdlib}',
        'io.github.mangi.eta.agent.runtime.ExecutionSafetyJvmTestKt'], check=True, cwd=root)
    if junit:
        subprocess.run(common + ['-cp', ':'.join([str(out)] + classpath), 'org.junit.runner.JUnitCore',
            'io.github.mangi.eta.agent.runtime.ExecutionLeaseRegistryTest',
            'io.github.mangi.eta.agent.runtime.ExecutionStopQueueTest'], check=True, cwd=root)
