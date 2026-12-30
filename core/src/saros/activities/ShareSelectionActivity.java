package saros.activities;

import com.thoughtworks.xstream.annotations.XStreamAlias;
import com.thoughtworks.xstream.annotations.XStreamAsAttribute;
import java.util.Objects;
import saros.filesystem.IResource;
import saros.filesystem.IResource.Type;
import saros.session.User;

/**
 * Activity broadcasting a session-wide {@link Action#INCLUDE} or {@link Action#EXCLUDE} change for
 * a shared file or folder. Requires write access on both sender and receiver side.
 */
@XStreamAlias("shareSelection")
public class ShareSelectionActivity extends AbstractResourceActivity<IResource> {

  public enum Action {
    INCLUDE,
    EXCLUDE
  }

  @XStreamAsAttribute
  @XStreamAlias("action")
  private final Action action;

  public ShareSelectionActivity(User source, IResource resource, Action action) {
    super(source, resource);

    if (resource == null) throw new IllegalArgumentException("resource must not be null");
    if (action == null) throw new IllegalArgumentException("action must not be null");
    if (resource.getType() != Type.FILE && resource.getType() != Type.FOLDER) {
      throw new IllegalArgumentException(
          "resource must be a FILE or FOLDER, got: " + resource.getType());
    }

    this.action = action;
  }

  public Action getAction() {
    return action;
  }

  @Override
  public boolean isValid() {
    return super.isValid() && getResource() != null && action != null;
  }

  @Override
  public void dispatch(IActivityReceiver receiver) {
    receiver.receive(this);
  }

  @Override
  public int hashCode() {
    return Objects.hash(super.hashCode(), action);
  }

  @Override
  public boolean equals(Object obj) {
    if (this == obj) return true;
    if (!super.equals(obj)) return false;
    if (!(obj instanceof ShareSelectionActivity)) return false;
    ShareSelectionActivity other = (ShareSelectionActivity) obj;
    return action == other.action;
  }

  @Override
  public String toString() {
    return "ShareSelectionActivity [action="
        + action
        + ", resource="
        + getResource()
        + ", source="
        + getSource()
        + "]";
  }
}
