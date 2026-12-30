package saros.net.xmpp.contact;

/** Exposes package-private {@link ContactStatus} constants for tests without cglib mocking. */
public final class ContactStatusTestHelper {
  private ContactStatusTestHelper() {}

  public static ContactStatus available() {
    return ContactStatus.TYPE_AVAILABLE;
  }
}
