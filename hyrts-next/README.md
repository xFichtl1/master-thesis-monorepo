# HyRTS Next

Refactor of **HyRTS** - Hybrid Regression Test Selection (Lingming Zhang, ICSE'18, *"Hybrid Regression Test Selection"*).
HyRTS analyzes two consecutive versions of a Java project, computes changes at the file level (smart bytecode checksums)
and the method level (per-method checksums, plus optional CFG basic-block diff), intersects them with per-test-class
coverage collected by a JVM agent, and runs only the affected JUnit test classes.

## What changed vs. the original research tool (`set.hyrts`)

| Area | Original | hyrts-next |
|---|---|---|
| Root package | `set.hyrts` | `org.hyrts.next` |
| Java / JUnit | Java 7, JUnit 3+4 | Java 8 bytecode, runs on JVMs 8–25, JUnit 4+5 |
| Build tools | Maven only | Maven + Gradle plugins, plus a debug CLI |
| Surefire hookup | agent self-attach + bytecode-rewriting Surefire's `execute()` + reflection into private fields | JaCoCo-style `argLine` property injection + `excludesFile` |
| JUnit hookup | bytecode instrumentation of JUnit internals | official listeners (`RunListener`, `LauncherSessionListener`/`TestExecutionListener` via ServiceLoader) |
| State | global mutable statics (`Properties`, `VersionDiff`, `CoverageData`) | immutable config + constructor injection; growable collector |
| Baseline update | overwritten **before** tests run (unsafe on aborted builds) | two-phase: `select` stages pending, `finalize` commits after the run |
| Persistence | Java serialization + text files misnamed `.gz` | versioned binary format, genuinely gzipped |
| Dropped | — | JUnit 3, MRTS variant, standalone stmt/branch coverage goals |

## Modules

| Module | Purpose |
|--------|---------|
| `hyrts-core`     | Pure analysis engine: config, change taxonomy, checksums, diff, RTS strategies, persistence |
| `hyrts-junit4`   | JUnit 4 `RunListener` -> test-class boundaries via 4.13 suite events |
| `hyrts-junit5`   | JUnit Platform listeners + opt-in `PostDiscoveryFilter` (ServiceLoader-registered) |
| `hyrts-agent-rt` | Agent runtime API (`org.hyrts.next.agent.rt`) for probes, collector and test-lifecycle bridge |
| `hyrts-agent`    | Agent |
| `hyrts-maven-plugin`  | Maven plugin for HyRTS |
| `hyrts-gradle-plugin` | Gradle plugin |
| `hyrts-cli`           | For debugging |

## Building

```sh
mvn install
gradle -p hyrts-gradle-plugin build
```

## Usage

Projects that **JUnit 4** must use **JUnit 4.13 or newer**.

### Maven

```xml
<plugin>
  <groupId>org.hyrts.next</groupId>
  <artifactId>hyrts-maven-plugin</artifactId>
  <version>0.1.0-SNAPSHOT</version>
  <executions>
    <execution>
      <goals>
        <goal>prepare-agent</goal> <!-- initialize: puts -javaagent into ${argLine} -->
        <goal>select</goal>        <!-- process-test-classes: diff + selection, sets surefire.excludesFile -->
        <goal>finalize</goal>      <!-- verify: commits the new baseline after the test run -->
      </goals>
    </execution>
  </executions>
</plugin>
<plugin>
  <artifactId>maven-surefire-plugin</artifactId>
  <configuration>
    <!-- JUnit 4 only. JUnit 5 needs no listener wiring (ServiceLoader) -->
    <properties>
      <property><name>listener</name><value>${hyrts.junit4.listener}</value></property>
    </properties>
  </configuration>
</plugin>
```

### Gradle

```kt
plugins {
    java
    id("org.hyrts.next") version "0.1.0-SNAPSHOT"
}
repositories { mavenLocal(); mavenCentral() }
tasks.test { useJUnitPlatform() } // required for coverage collection (JUnit 4 via junit-vintage-engine)
hyrts {
    // optional, see the parameter table
}
```

`settings.gradle.kts` also needs `mavenLocal()` in `pluginManagement.repositories`

### Parameters

All optional. Maven: set them in `<configuration>` or as `-D<property>`; Gradle: in `hyrts { }`.

| Maven (`-D` property) | Gradle `hyrts { }` | Default | Meaning | Consider |
|---|---|---|---|---|
| `rtsVariant` (`hyrts.rtsVariant`) | `rtsVariant` | unset → `HYRTS` | `FRTS` (file level only), `HYRTS` (basic hybrid, legacy `mvn hyrts:HyRTS`), `HYRTS_F` (AIM+DIM → file level, fastest), `HYRTS_B` (+ basic-block diff) | After switching, make sure to delete the state directory. |
| `coverageLevel` (`hyrts.coverageLevel`) | `coverageLevel` | derived from variant | `CLASS`, `METH`, `BLOCK` | Leave unset, except you know what you are doing. |
| `hybridLevel` (`hyrts.hybridLevel`) | `hybridLevel` | variant preset | Method-change types to transform to file level, as `MethodChangeType` names (`DELETED_STATIC_INITIALIZER` … `CHANGED_INSTANCE_METHOD`, the paper's `a`-`l`) | - |
| `executionMode` (`hyrts.executionMode`) | `executionMode` | `ONLINE` | `ONLINE` collects fresh coverage during the selected run (AEC); `OFFLINE` only executes (AE) | `OFFLINE` installs no instrumentation, so coverage is not refreshed. |
| `traceRTInfo` (`hyrts.traceRTInfo`) | `traceRTInfo` | `true` | Record runtime receiver types for safe lookup-change matching | Basic HyRTS only - ignored when hybridLevel covers AIM+DIM. |
| `traceLib` (`hyrts.traceLib`) | `traceLib` | `false` | Also diff and instrument third-party jar classes | Instruments every dependency class (more agent overhead). Only useful if library upgrades should trigger selection. |
| `includes` / `excludes` (`hyrts.includes` / `hyrts.excludes`) | `includes` / `excludes` | empty | Ant-glob class patterns (include, then exclude) limiting what is diffed and instrumented | - |
| `stateDirectory` (`hyrts.stateDirectory`) | `stateDir` | `<module>/.hyrts/unit` | Where to store State for Unit Tests | Should be a path that persists between CI-runs. |
| `itStateDirectory` (`hyrts.it.stateDirectory`, `prepare-agent-integration` only) | - | `<module>/.hyrts/integration` | Where to store State for Integration Tests | Must differ from the unit `stateDirectory`. Should be a path that persists between CI-runs. |
| `propertyName` (`hyrts.propertyName`, `prepare-agent`) / (`hyrts.it.propertyName`, `prepare-agent-integration`) | - | `argLine` / `failsafeArgLine` | Property receiving the `-javaagent` argument | Failsafe needs `<argLine>${failsafeArgLine}</argLine>`. |
| `excludesFilePropertyName` (`hyrts.excludesFilePropertyName`, `select`) | - | `surefire.excludesFile` | Property pointed at the generated excludes file | Set to `failsafe.excludesFile` for the IT execution (see below). |
| `timingFile` (`hyrts.timingFile`) | `timingFile` | unset (off) | JSON with `selectSeconds` (whole select goal/task), `selectPipelineSeconds` (diff + selection only), `finalizeSeconds` | Overwritten by every `select`. |
| `debug` (`hyrts.debug`) | `debug` | `false` | Verbose agent logging | - |
| `skip` (`hyrts.skip`) | `skip` | `false` | Turns HyRTS off | - |

**Integration tests (Failsafe)** need their own selection, next to the unit-test one.
`prepare-agent-integration` only collects coverage, add `select` and `finalize` to the same execution.

```xml
<execution>
  <id>integration</id>
  <goals>
    <goal>prepare-agent-integration</goal>
    <goal>select</goal>
    <goal>finalize</goal>
  </goals>
  <configuration>
    <stateDirectory>${project.basedir}/.hyrts/integration</stateDirectory>
    <excludesFilePropertyName>failsafe.excludesFile</excludesFilePropertyName>
  </configuration>
</execution>
```
