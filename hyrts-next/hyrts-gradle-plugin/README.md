# hyrts-gradle-plugin

## Prerequisites

1. Install the Maven reactor to `~/.m2`
2. The consuming project must use **`useJUnitPlatform()`** (JUnit 5, or JUnit 4 via
   `junit-vintage-engine`).

## Building and testing the plugin

```sh
cd hyrts-gradle-plugin
./gradlew build
./gradlew functionalTest
```

## Consuming it from another project

### Option A - via `mavenLocal()`

Publish the plugin (and its marker) to `~/.m2`:
```
./gradlew publishToMavenLocal
```
Then in the **consuming** project:

`settings.gradle.kts`
```kt
pluginManagement {
    repositories {
        mavenLocal()          // the hyrts plugin + its marker
        gradlePluginPortal()  // everything else
    }
}
```

`build.gradle.kts`
```kt
plugins {
    java
    id("org.hyrts.next") version "0.1.0-SNAPSHOT"
}
repositories {
    mavenLocal()
    mavenCentral()
}
tasks.test { useJUnitPlatform() }
```

### Option B - via a composite build (`includeBuild`)

`settings.gradle.kts` of the consuming project:
```kt
pluginManagement {
    includeBuild("/abs/path/to/hyrts-next-prototype/hyrts-gradle-plugin")
    repositories { mavenLocal(); gradlePluginPortal() }
}
```

`build.gradle.kts`
```kt
plugins {
    java
    id("org.hyrts.next") // doesn't need a version
}
repositories { mavenLocal(); mavenCentral() }
tasks.test { useJUnitPlatform() }
```
