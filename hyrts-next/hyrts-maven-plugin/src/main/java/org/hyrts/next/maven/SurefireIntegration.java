/*
 * Publishes the FQCN of hyrts-junit4's HyRtsRunListener as a project property
 * (hyrts.junit4.listener) whenever the consuming project depends on JUnit 4.
 */
package org.hyrts.next.maven;

import org.apache.maven.model.Dependency;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.logging.Log;
import org.apache.maven.project.MavenProject;

final class SurefireIntegration {

    /** Published project property */
    static final String LISTENER_PROPERTY_NAME = "hyrts.junit4.listener";

    /**
     * Lowest JUnit 4 version that fires the testSuiteStarted/testSuiteFinished events HyRtsRunListener uses as
     * class boundaries.
     */
    static final int MIN_MAJOR = 4;
    static final int MIN_MINOR = 13;

    private static final String JUNIT4_RUN_LISTENER_CLASS = "org.hyrts.next.junit4.HyRtsRunListener";
    private static final String JUNIT4_GROUP_ID = "junit";
    private static final String JUNIT4_ARTIFACT_ID = "junit";

    private SurefireIntegration() {
    }

    static void registerJUnit4Listener(MavenProject project, Log log) throws MojoExecutionException {
        Dependency junit4 = findJUnit4(project);
        if (junit4 == null) {
            return;
        }
        enforceMinimumVersion(junit4.getVersion(), log);
        if (project.getProperties().getProperty(LISTENER_PROPERTY_NAME) != null) {
            return;
        }
        project.getProperties().setProperty(LISTENER_PROPERTY_NAME, JUNIT4_RUN_LISTENER_CLASS);
        log.info("hyrts: detected junit:junit dependency, published " + LISTENER_PROPERTY_NAME + "="
                + JUNIT4_RUN_LISTENER_CLASS + " - wire it into Surefire/Failsafe's own "
                + "<properties><property><name>listener</name><value>${" + LISTENER_PROPERTY_NAME
                + "}</value></property></properties> yourself.");
    }

    static void enforceMinimumVersion(String version, Log log) throws MojoExecutionException {
        int[] mm = parseMajorMinor(version);
        if (mm == null) {
            log.debug("hyrts: could not parse junit:junit version '" + version
                    + "'; deferring the 4.13+ check to the runtime listener guard");
            return;
        }
        boolean supported = mm[0] > MIN_MAJOR || (mm[0] == MIN_MAJOR && mm[1] >= MIN_MINOR);
        if (!supported) {
            throw new MojoExecutionException("HyRTS requires JUnit " + MIN_MAJOR + "." + MIN_MINOR
                    + "+, but this project declares junit:junit:" + version + ". Upgrade junit to"
                    + "4.13.2 or newer.");
        }
    }

    static boolean usesJUnit4(MavenProject project) {
        return findJUnit4(project) != null;
    }

    private static Dependency findJUnit4(MavenProject project) {
        for (Dependency dependency : project.getDependencies()) {
            if (JUNIT4_GROUP_ID.equals(dependency.getGroupId())
                    && JUNIT4_ARTIFACT_ID.equals(dependency.getArtifactId())) {
                return dependency;
            }
        }
        return null;
    }

    private static int[] parseMajorMinor(String version) {
        if (version == null) {
            return null;
        }
        String[] parts = version.split("\\.");
        if (parts.length < 2) {
            return null;
        }
        try {
            return new int[]{Integer.parseInt(parts[0].trim()), Integer.parseInt(parts[1].trim())};
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
