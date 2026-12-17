/*
 * Deletes the project's HyRTS state directory (committed + pending) to force full retest-all
 * with fresh coverage collection.
 */
package org.hyrts.next.gradle;

import org.gradle.api.DefaultTask;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.TaskAction;
import org.hyrts.next.core.store.StateDirectory;

import java.io.IOException;

public abstract class HyRtsCleanTask extends DefaultTask {

    @Internal
    public abstract DirectoryProperty getStateDir();

    @Input
    public abstract Property<Boolean> getSkip();

    @TaskAction
    public void clean() throws IOException {
        if (getSkip().get()) {
            getLogger().lifecycle("hyrtsCleanState skipped (hyrts.skip=true)");
            return;
        }
        StateDirectory stateDirectory = new StateDirectory(
                getStateDir().get().getAsFile().toPath());
        boolean deleted = stateDirectory.deleteAll();
        if (deleted) {
            getLogger().lifecycle("deleted HyRTS state directory - the next build will retest all");
        } else {
            getLogger().lifecycle("no HyRTS state directory to delete (nothing to clean)");
        }
    }
}
