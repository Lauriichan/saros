package saros.negotiation;

import saros.negotiation.NegotiationTools.CancelOption;
import saros.net.IReceiver;
import saros.net.ITransmitter;
import saros.net.xmpp.JID;
import saros.session.ISarosSession;
import saros.session.ISarosSessionManager;

/** Minimal concrete {@link ResourceNegotiation} test stub requiring no bytecode mocking. */
public class StubResourceNegotiation extends ResourceNegotiation {

  private final Runnable onCancel;
  private int cancelCount;
  private String lastCancelMessage;
  private CancelOption lastCancelOption;

  public StubResourceNegotiation(
      String id,
      JID peer,
      ISarosSessionManager sessionManager,
      ISarosSession session,
      ITransmitter transmitter,
      IReceiver receiver,
      Runnable onCancel) {
    super(id, peer, sessionManager, session, null, null, null, transmitter, receiver);
    this.onCancel = onCancel;
  }

  @Override
  public synchronized boolean localCancel(String errorMessage, CancelOption cancelOption) {
    cancelCount++;
    lastCancelMessage = errorMessage;
    lastCancelOption = cancelOption;
    if (onCancel != null) {
      onCancel.run();
    }
    return true;
  }

  @Override
  protected void executeCancellation() {
    // NOP
  }

  public synchronized int getCancelCount() {
    return cancelCount;
  }

  public synchronized String getLastCancelMessage() {
    return lastCancelMessage;
  }

  public synchronized CancelOption getLastCancelOption() {
    return lastCancelOption;
  }
}
