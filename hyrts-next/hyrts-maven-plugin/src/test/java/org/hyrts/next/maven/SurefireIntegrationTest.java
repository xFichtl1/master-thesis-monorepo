package org.hyrts.next.maven;

import org.apache.maven.model.Dependency;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.logging.SystemStreamLog;
import org.apache.maven.project.MavenProject;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SurefireIntegrationTest {

    @Test
    void detectsJUnit4Dependency() {
        MavenProject project = new MavenProject();
        project.getModel().addDependency(junit4Dependency());

        assertTrue(SurefireIntegration.usesJUnit4(project));
    }

    @Test
    void noJUnit4DependencyIsNotDetected() {
        MavenProject project = new MavenProject();

        Dependency other = new Dependency();
        other.setGroupId("org.junit.jupiter");
        other.setArtifactId("junit-jupiter-engine");
        project.getModel().addDependency(other);

        assertFalse(SurefireIntegration.usesJUnit4(project));
    }

    @Test
    void publishesListenerPropertyWhenJUnit4Present() throws Exception {
        MavenProject project = new MavenProject();
        project.getModel().addDependency(junit4Dependency());

        SurefireIntegration.registerJUnit4Listener(project, new SystemStreamLog());

        assertEquals("org.hyrts.next.junit4.HyRtsRunListener",
                project.getProperties().getProperty(SurefireIntegration.LISTENER_PROPERTY_NAME));
    }

    @Test
    void doesNotPublishPropertyWithoutJUnit4() throws Exception {
        MavenProject project = new MavenProject();

        SurefireIntegration.registerJUnit4Listener(project, new SystemStreamLog());

        assertNull(project.getProperties().getProperty(SurefireIntegration.LISTENER_PROPERTY_NAME));
    }

    @Test
    void doesNotOverwriteAnExistingPropertyValue() throws Exception {
        MavenProject project = new MavenProject();
        project.getModel().addDependency(junit4Dependency());
        project.getProperties().setProperty(SurefireIntegration.LISTENER_PROPERTY_NAME, "some.Custom.Listener");

        SurefireIntegration.registerJUnit4Listener(project, new SystemStreamLog());

        assertEquals("some.Custom.Listener",
                project.getProperties().getProperty(SurefireIntegration.LISTENER_PROPERTY_NAME));
    }

    @Test
    void failsTheBuildOnJUnit4BelowMinimum() {
        MavenProject project = new MavenProject();
        Dependency old = junit4Dependency();
        old.setVersion("4.12");
        project.getModel().addDependency(old);

        MojoExecutionException e = assertThrows(MojoExecutionException.class,
                () -> SurefireIntegration.registerJUnit4Listener(project, new SystemStreamLog()));
        assertTrue(e.getMessage().contains("4.13"));
        assertNull(project.getProperties().getProperty(SurefireIntegration.LISTENER_PROPERTY_NAME),
                "must not publish the listener property when the version is rejected");
    }

    @Test
    void doesNotBlockWhenVersionIsNullOrUnparseable() throws Exception {
        MavenProject nullVersion = new MavenProject();
        Dependency dep = junit4Dependency();
        dep.setVersion(null);
        nullVersion.getModel().addDependency(dep);
        SurefireIntegration.registerJUnit4Listener(nullVersion, new SystemStreamLog());
        assertEquals("org.hyrts.next.junit4.HyRtsRunListener",
                nullVersion.getProperties().getProperty(SurefireIntegration.LISTENER_PROPERTY_NAME));

        MavenProject rangeVersion = new MavenProject();
        Dependency range = junit4Dependency();
        range.setVersion("${junit.version}");
        rangeVersion.getModel().addDependency(range);
        SurefireIntegration.registerJUnit4Listener(rangeVersion, new SystemStreamLog());
    }

    private static Dependency junit4Dependency() {
        Dependency dependency = new Dependency();
        dependency.setGroupId("junit");
        dependency.setArtifactId("junit");
        dependency.setVersion("4.13.2");
        dependency.setScope("test");
        return dependency;
    }
}
