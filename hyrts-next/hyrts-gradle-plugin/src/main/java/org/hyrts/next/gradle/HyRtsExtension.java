/* 'hyrts { }' DSL extension */
package org.hyrts.next.gradle;

import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.Property;

public abstract class HyRtsExtension {

    public abstract Property<String> getRtsVariant();

    public abstract Property<String> getCoverageLevel();

    public abstract Property<String> getExecutionMode();

    public abstract ListProperty<String> getHybridLevel();

    public abstract Property<Boolean> getTraceLib();

    public abstract Property<Boolean> getTraceRTInfo();

    public abstract Property<Boolean> getDebug();

    public abstract DirectoryProperty getStateDir();

    public abstract ListProperty<String> getIncludes();

    public abstract ListProperty<String> getExcludes();

    public abstract Property<Boolean> getSkip();

    public abstract RegularFileProperty getTimingFile();
}
