package saros.gradle.eclipse.configurator;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.jar.Manifest;
import org.gradle.api.GradleException;
import org.gradle.api.Project;

public class OsgiDependencyConfigurator {

  private static final String REQUIRE_BUNDLE_KEY = "Require-Bundle";

  private static final String ECLIPSE_4_42_VERSION = "4.42.0";
  private static final String ECLIPSE_4_42_SWT_VERSION = "3.136.0";

  /**
   * Exact Maven Central coordinates for Eclipse 2026-12 (Platform 4.42.0) bundles.
   */
  private static final Map<String, String> ECLIPSE_4_42_BUNDLES =
      Map.ofEntries(
          Map.entry("org.eclipse.ui", "org.eclipse.platform:org.eclipse.ui:3.210.0"),
          Map.entry(
              "org.eclipse.core.runtime", "org.eclipse.platform:org.eclipse.core.runtime:3.35.100"),
          Map.entry(
              "org.eclipse.ui.workbench.texteditor",
              "org.eclipse.platform:org.eclipse.ui.workbench.texteditor:3.20.300"),
          Map.entry("org.eclipse.jface", "org.eclipse.platform:org.eclipse.jface:3.41.0"),
          Map.entry("org.eclipse.jface.text", "org.eclipse.platform:org.eclipse.jface.text:3.32.0"),
          Map.entry("org.eclipse.ui.editors", "org.eclipse.platform:org.eclipse.ui.editors:3.23.0"),
          Map.entry(
              "org.eclipse.core.resources",
              "org.eclipse.platform:org.eclipse.core.resources:3.25.0"),
          Map.entry("org.eclipse.ui.ide", "org.eclipse.platform:org.eclipse.ui.ide:3.24.0"),
          Map.entry("org.eclipse.ui.forms", "org.eclipse.platform:org.eclipse.ui.forms:3.14.300"),
          Map.entry(
              "org.eclipse.ui.console", "org.eclipse.platform:org.eclipse.ui.console:3.17.200"),
          Map.entry(
              "org.eclipse.core.expressions",
              "org.eclipse.platform:org.eclipse.core.expressions:3.9.800"),
          Map.entry(
              "org.eclipse.equinox.security",
              "org.eclipse.platform:org.eclipse.equinox.security:1.4.700"),
          Map.entry(
              "org.eclipse.core.filesystem",
              "org.eclipse.platform:org.eclipse.core.filesystem:1.12.0"),
          Map.entry(
              "org.eclipse.swt", "org.eclipse.platform:org.eclipse.swt:" + ECLIPSE_4_42_SWT_VERSION),
          Map.entry("org.eclipse.jdt.core", "org.eclipse.jdt:org.eclipse.jdt.core:3.48.0"),
          Map.entry("org.eclipse.jdt.ui", "org.eclipse.jdt:org.eclipse.jdt.ui:3.40.0"),
          Map.entry(
              "org.eclipse.jdt.launching", "org.eclipse.jdt:org.eclipse.jdt.launching:3.25.0"));

  private final Project project;

  public OsgiDependencyConfigurator(Project project) {
    this.project = project;
  }

  /**
   * Add bundle dependencies as maven artifact dependencies.
   *
   * @param manifestFile The manifest file that contains a list of dependencies specified in the
   *     'Require-Bundle' entry.
   * @param eclipseVersion The eclipse version which implies the bundle version of the dependencies.
   */
  public void addDependencies(
      File manifestFile, List<String> excludeManifestDependencies, String eclipseVersion) {
    String requireBundleValue = getRequireBundleValue(manifestFile);
    if (requireBundleValue == null) {
      throw new GradleException(
          "Unable to add dependencies, because the 'Require-Bundle' entry is missing in the manifest file: "
              + manifestFile.getAbsolutePath());
    }
    String[] bundles = parseRequireBundleValue(requireBundleValue, excludeManifestDependencies);

    if (!ECLIPSE_4_42_VERSION.equals(eclipseVersion)) {
      throw new GradleException(
          "Unsupported Eclipse version: "
              + eclipseVersion
              + ". Only Eclipse "
              + ECLIPSE_4_42_VERSION
              + " is configured.");
    }

    addEclipse442Dependencies(bundles);
  }

  private void addEclipse442Dependencies(String[] bundles) {
    for (String bundleId : bundles) {
      String coordinate = ECLIPSE_4_42_BUNDLES.get(bundleId);
      if (coordinate == null) {
        throw new GradleException(
            "Unknown Eclipse 4.42.0 bundle in MANIFEST.MF Require-Bundle: " + bundleId);
      }
      project.getDependencies().add("implementation", coordinate);
    }

    String swtNativeNotation = resolveSwtNativeNotation();
    project.getDependencies().add("implementation", swtNativeNotation);
    project
        .getConfigurations()
        .all(
            configuration ->
                configuration
                    .getResolutionStrategy()
                    .dependencySubstitution(
                        substitutions ->
                            substitutions
                                .substitute(
                                    substitutions.module(
                                        "org.eclipse.platform:org.eclipse.swt.${osgi.platform}"))
                                .using(substitutions.module(swtNativeNotation))));
  }

  private static String resolveSwtNativeNotation() {
    String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
    String arch = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
    boolean isArm64 = arch.contains("aarch64") || arch.contains("arm64");

    String fragment;
    if (os.contains("win")) {
      fragment = "org.eclipse.swt.win32.win32.x86_64";
    } else if (os.contains("mac")) {
      fragment =
          isArm64 ? "org.eclipse.swt.cocoa.macosx.aarch64" : "org.eclipse.swt.cocoa.macosx.x86_64";
    } else {
      fragment =
          isArm64 ? "org.eclipse.swt.gtk.linux.aarch64" : "org.eclipse.swt.gtk.linux.x86_64";
    }
    return "org.eclipse.platform:" + fragment + ":" + ECLIPSE_4_42_SWT_VERSION;
  }

  /**
   * Returns the value of "Require-Bundle: <value>" of an osgi manifest.
   *
   * @param manifestFile Manifest file.
   * @return value of the Require-Bundle entry if available. Otherwise null.
   */
  private static String getRequireBundleValue(File manifestFile) {
    String bundleValue;

    try (FileInputStream manifestStream = new FileInputStream(manifestFile)) {
      Manifest manifest = new Manifest(manifestStream);
      bundleValue = manifest.getMainAttributes().getValue(REQUIRE_BUNDLE_KEY);
    } catch (IOException e) {
      throw new GradleException(
          "Unable to determine the bundle dependencies defined in manifest: "
              + manifestFile.getAbsolutePath(),
          e);
    }
    return bundleValue;
  }

  /**
   * Returns all bundles specified in the value string of a 'Require-Bundle' entry without the
   * bundles specified in {@code bundlesToExclude}.
   *
   * @param value The Require-Bundle entry value (e.g. {@code
   *     "org.eclipse.ui.forms,org.eclipse.jdt.core;resolution:=optional"}).
   * @param bundlesToExclude List of bundles to exclude (e.g. {@code ["saros.core"]}).
   * @return return array containing all required (not excluded) bundles specified in {@code value}.
   */
  private static String[] parseRequireBundleValue(String value, List<String> bundlesToExclude) {
    return Arrays.stream(value.split(","))
        .map(it -> it.split(";")[0].trim())
        .filter(it -> !bundlesToExclude.contains(it))
        .toArray(String[]::new);
  }
}
