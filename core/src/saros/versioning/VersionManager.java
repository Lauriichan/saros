package saros.versioning;

import java.util.Objects;
import org.apache.log4j.Logger;
import saros.annotations.Component;
import saros.communication.InfoManager;
import saros.context.IContextKeyBindings.SarosVersion;
import saros.net.xmpp.contact.XMPPContact;

/**
 * Component for figuring out whether two Saros plug-in instances with known Version are compatible.
 *
 * <p>When both peers advertise a {@link #CORE_VERSION_KEY core version}, compatibility is checked
 * against the shared {@code saros.core} version so that different IDE plugins (e.g. Saros for
 * Eclipse and Saros for IntelliJ) built on the same core protocol can interoperate. Otherwise,
 * compatibility falls back to comparing the plugin versions directly.
 *
 * @see Version#determineCompatibilityWith(Version)
 */
@Component(module = "core")
public class VersionManager {

  public static final String VERSION_KEY = "version";
  public static final String CORE_VERSION_KEY = "core_version";
  public static final String CORE_VERSION = "17.0.0";

  private static final long INFO_WAIT_TIMEOUT_MS = 3000L;
  private static final long INFO_WAIT_INTERVAL_MS = 100L;

  private static final Logger log = Logger.getLogger(VersionManager.class);

  private final Version localVersion;
  private final Version localCoreVersion;
  private final InfoManager infoManager;

  public VersionManager(@SarosVersion String version, InfoManager infoManager) {
    this.localVersion = Version.parseVersion(version);
    this.localCoreVersion = Version.parseVersion(CORE_VERSION);

    if (this.localVersion == Version.INVALID) {
      throw new IllegalArgumentException("version string is malformed: " + version);
    }

    this.infoManager = infoManager;
    infoManager.setLocalInfo(CORE_VERSION_KEY, localCoreVersion.toString());
    infoManager.setLocalInfo(VERSION_KEY, localVersion.toString());
  }

  /**
   * Determines the version compatibility with the given contact.
   *
   * @param contact the remote party
   * @return the {@link VersionCompatibilityResult VersionCompatibilityResult}
   */
  public VersionCompatibilityResult determineVersionCompatibility(XMPPContact contact) {
    Objects.requireNonNull(contact, "contact is needed");

    String versionString = infoManager.getRemoteInfo(contact, VERSION_KEY).orElse(null);

    if (versionString == null) {
      log.info("remote version not cached for: " + contact + ", requesting info exchange");
      versionString = requestRemoteVersion(contact);
    }

    if (versionString == null) {
      log.warn("remote version not found for: " + contact);
      return new VersionCompatibilityResult(Compatibility.UNKNOWN, localVersion, Version.INVALID);
    }

    Version remoteVersion = Version.parseVersion(versionString);

    if (remoteVersion == Version.INVALID) {
      log.warn("contact: " + contact + ", remote version string is invalid: " + versionString);
      return new VersionCompatibilityResult(Compatibility.UNKNOWN, localVersion, Version.INVALID);
    }

    String remoteCoreVersionString =
        infoManager.getRemoteInfo(contact, CORE_VERSION_KEY).orElse(null);
    if (remoteCoreVersionString != null) {
      Version remoteCoreVersion = Version.parseVersion(remoteCoreVersionString);
      if (remoteCoreVersion != Version.INVALID) {
        Compatibility coreCompatibility =
            localCoreVersion.determineCompatibilityWith(remoteCoreVersion);
        return new VersionCompatibilityResult(coreCompatibility, localVersion, remoteVersion);
      }
      log.warn(
          "contact: " + contact + ", remote core version string is invalid: " + remoteCoreVersionString);
    }

    Compatibility compatibility = localVersion.determineCompatibilityWith(remoteVersion);
    return new VersionCompatibilityResult(compatibility, localVersion, remoteVersion);
  }

  private String requestRemoteVersion(XMPPContact contact) {
    infoManager.sendInfo(contact);

    long deadline = System.currentTimeMillis() + INFO_WAIT_TIMEOUT_MS;
    while (System.currentTimeMillis() < deadline) {
      String versionString = infoManager.getRemoteInfo(contact, VERSION_KEY).orElse(null);
      if (versionString != null) {
        return versionString;
      }

      try {
        Thread.sleep(INFO_WAIT_INTERVAL_MS);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        break;
      }
    }

    return infoManager.getRemoteInfo(contact, VERSION_KEY).orElse(null);
  }
}
