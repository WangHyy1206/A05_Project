# RUNNABILITY REPORT

## Status

**Core, compaction, and benchmark are tested; direct Swing application startup is verified.**

The project compiles for Java 25, the Maven Wrapper works from the workspace path, all 36 tests pass, and the executable JAR contains its declared `kvdb.gui.MainWindow` class. A direct Java 25 launch remained running, and Windows reported the expected top-level window title and a nonzero window handle. Standard output and standard error were empty. No pixel-level inspection or control interaction was performed in this run.

## SPEC coverage

| Requirement | Status / verification |
|---|---|
| Append-only log and 8-byte header | Implemented; codec and storage tests pass |
| PUT/upsert, GET with CRC validation, DELETE/tombstone | Implemented; storage tests pass |
| Inclusive RANGE and invalid-range result | Implemented; storage tests pass; GUI displays a warning for invalid bounds |
| REOPEN/replay, partial/corrupt-tail truncation | Implemented; storage tests pass; GUI reports truncated bytes on startup and REOPEN |
| Ordered TreeMap, Skip List, and B+ tree indexes | Implemented; existing index/oracle tests pass |
| Stats for GET/RANGE | Implemented; storage tests assert read counts |
| Fsync EVERY_WRITE, BATCH(n), NONE; default BATCH(100) | Implemented in `LogStore` |
| COMPACT to sorted live records, forced temp file, atomic replacement | Implemented; tests cover live values, updates/deletes, empty logs, reopen, and stale temp cleanup |
| Swing UI / application entry point | `kvdb.gui.MainWindow` implements PUT, GET, DELETE, RANGE, REOPEN, and COMPACT; direct startup and OS-reported window handle/title verified. UI controls were not exercised in this run. |
| Workload generation | Deterministic seeded PUT/GET/DELETE/RANGE generator implemented; tests cover repeatability and bounds |
| Benchmark | Runner compares identical workloads across TreeMap, Skip List, and B+ tree; tests verify equivalent final state and read metrics |

No separate requirement for a CLI or HTTP service appears in `SPEC.md`. `Compactor`, `Workload`, `Benchmark`, and GUI sources were absent before this implementation and have now been added.

## Verification performed

Environment: JDK `25.0.3` LTS, compiler release `25`, Maven Wrapper `3.3.4` using Apache Maven `3.9.6`. `JAVA_HOME` was set for each command to `C:\Program Files\Java\jdk-25.0.3`; it is not configured persistently.

```powershell
$env:JAVA_HOME = "C:\Program Files\Java\jdk-25.0.3"
.\mvnw.cmd clean test
.\mvnw.cmd clean package
```

- Wrapper bootstrap: **SUCCESS**, Maven Wrapper `3.3.4` downloaded/used Maven `3.9.6` from the workspace path containing spaces.
- Clean test build: **BUILD SUCCESS**, Maven compiled with `release 25`.
- Full test suite: **36 tests, 0 failures, 0 errors, 0 skipped**. This includes all 30 pre-existing tests and 6 new tests.
- Test suites: BenchmarkTest (1), WorkloadTest (2), BPlusTreeIndexTest (8), LogStoreTest (9), RecordCodecTest (7), SkipListIndexTest (4), SmokeTest (2), OracleTest (3).
- Clean package build: **BUILD SUCCESS**, produced `target\mini-kvdb-1.0-SNAPSHOT.jar`.
- JAR inspection confirms `Build-Jdk-Spec: 25`, `Main-Class: kvdb.gui.MainWindow`, and inclusion of `MainWindow`, `Compactor`, `Workload`, and `Benchmark` classes.
- Runtime dependencies: `pom.xml` declares JUnit only with test scope; production code has no third-party runtime dependencies. The GUI uses the JDK's Swing/AWT libraries and the project's compiled classes, so `target\classes` is the complete runtime classpath.
- Compiled class and packaged JAR were present before launch.
- Direct GUI launch (working directory `C:\Users\THIS PC\Documents\A05_Project`):

  ```powershell
  & "C:\Program Files\Java\jdk-25.0.3\bin\java.exe" -cp "target\classes" kvdb.gui.MainWindow "C:\Users\THISPC~1\AppData\Local\Temp\a05-gui-39642c30ea764d4fac1c495ce6285a5d.log"
  ```

- Process `28004` remained running after 10 seconds and at a subsequent check. Windows reported `MainWindowTitle: Mini Key-Value Database` and `MainWindowHandle: 134034` (nonzero), confirming that the Swing top-level window was created and registered.
- Captured standard output: **empty (0 bytes)**. Captured standard error: **empty (0 bytes)**.
- The window was not visually inspected and its controls were not exercised in this run.

## Running

Direct GUI command (run from the project root; production classpath has no third-party dependencies):

```powershell
& "C:\Program Files\Java\jdk-25.0.3\bin\java.exe" -cp "target\classes" kvdb.gui.MainWindow [log-file]
```

Default log path is `data\data.log`.

Benchmark entry point:

```powershell
& "$env:JAVA_HOME\bin\java.exe" -cp target\classes kvdb.bench.Benchmark [operationCount] [keySpace] [seed]
```

The benchmark runner itself is covered by tests; the CLI command has not been separately run.

## Completion and remaining verification

- Database core and compaction: implemented and tested.
- Workload and benchmark modules: implemented and tested against all three indexes.
- GUI entry point: direct runtime startup verified; Windows reported the expected window title and a valid main-window handle. Controls were not exercised.
- Submission/demo readiness: build, tests, packaging, and GUI startup are verified. Interactive GUI behavior remains outside this run's verification.
