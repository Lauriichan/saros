package saros.net.internal;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.jivesoftware.smack.packet.Message;
import org.jivesoftware.smack.packet.Packet;
import org.jivesoftware.smack.packet.PacketExtension;
import org.junit.Test;
import saros.communication.extensions.PingExtension;
import saros.communication.extensions.PongExtension;
import saros.net.DispatchThreadContext;
import saros.net.stream.StreamMode;
import saros.net.xmpp.JID;
import saros.net.xmpp.XMPPConnectionService;

public class XMPPReceiverKeepAliveTest {

  private static final String SESSION_ID = "keepalive-test-session";
  private static final JID SENDER = new JID("alice@example.com/Saros");
  private static final JID RECIPIENT = new JID("bob@example.com/Saros");

  private static XMPPReceiver newReceiver(DispatchThreadContext dispatchContext) {
    XMPPConnectionService connectionService = new XMPPConnectionService(null, null);
    DataTransferManager dataTransferManager =
        new DataTransferManager(connectionService, null, null);
    return new XMPPReceiver(dispatchContext, connectionService, dataTransferManager);
  }

  private static Message messageWith(PacketExtension extension) {
    Message msg = new Message();
    msg.setFrom(SENDER.getRAW());
    msg.setTo(RECIPIENT.getRAW());
    msg.addExtension(extension);
    return msg;
  }

  private static BinaryXMPPExtension binaryExtension(
      String namespace, String elementName, PacketExtension extension) {
    TransferDescription desc =
        TransferDescription.newDescription()
            .setNamespace(namespace)
            .setElementName(elementName)
            .setSender(SENDER)
            .setRecipient(RECIPIENT)
            .setCompressContent(false);
    BinaryXMPPExtension binary = new BinaryXMPPExtension(StreamMode.SOCKS5_MEDIATED, desc, 1);
    byte[] payload = extension.toXML().getBytes(StandardCharsets.UTF_8);
    binary.isLastChunk();
    binary.setPayload(payload.length, payload);
    return binary;
  }

  @Test
  public void testPingAndPongPacketsBypassBlockedDispatchThread() throws Exception {
    DispatchThreadContext dispatchContext = new DispatchThreadContext();
    XMPPReceiver receiver = newReceiver(dispatchContext);

    CountDownLatch dispatchBlocked = new CountDownLatch(1);
    CountDownLatch releaseDispatch = new CountDownLatch(1);
    AtomicReference<Thread> dispatchThreadRef = new AtomicReference<>();

    CountDownLatch pingReceived = new CountDownLatch(1);
    CountDownLatch pongReceived = new CountDownLatch(1);
    CountDownLatch regularReceived = new CountDownLatch(1);
    AtomicReference<Thread> pingThreadRef = new AtomicReference<>();
    AtomicReference<Thread> pongThreadRef = new AtomicReference<>();

    receiver.addPacketListener(
        packet -> {
          pingThreadRef.set(Thread.currentThread());
          pingReceived.countDown();
        },
        PingExtension.PROVIDER.getPacketFilter(SESSION_ID));
    receiver.addPacketListener(
        packet -> {
          pongThreadRef.set(Thread.currentThread());
          pongReceived.countDown();
        },
        PongExtension.PROVIDER.getPacketFilter(SESSION_ID));
    receiver.addPacketListener(
        packet -> regularReceived.countDown(),
        packet -> "regular-msg".equals(packet.getPacketID()));

    try {
      dispatchContext.executeAsDispatch(
          () -> {
            dispatchThreadRef.set(Thread.currentThread());
            dispatchBlocked.countDown();
            try {
              releaseDispatch.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
              Thread.currentThread().interrupt();
            }
          });
      assertTrue(dispatchBlocked.await(2, TimeUnit.SECONDS));

      Message regular = new Message();
      regular.setPacketID("regular-msg");
      receiver.processPacket(regular);
      receiver.processPacket(messageWith(PingExtension.PROVIDER.create(new PingExtension(SESSION_ID))));
      receiver.processPacket(messageWith(PongExtension.PROVIDER.create(new PongExtension(SESSION_ID))));

      assertTrue(
          "Ping packet should dispatch while DispatchThreadContext is blocked",
          pingReceived.await(2, TimeUnit.SECONDS));
      assertTrue(
          "Pong packet should dispatch while DispatchThreadContext is blocked",
          pongReceived.await(2, TimeUnit.SECONDS));
      assertEquals(1, regularReceived.getCount());
      assertNotEquals(dispatchThreadRef.get(), pingThreadRef.get());
      assertNotEquals(dispatchThreadRef.get(), pongThreadRef.get());

      releaseDispatch.countDown();
      assertTrue(
          "Regular packet should dispatch once DispatchThreadContext unblocks",
          regularReceived.await(2, TimeUnit.SECONDS));
    } finally {
      releaseDispatch.countDown();
      receiver.dispose();
      dispatchContext.dispose();
    }
  }

  @Test
  public void testPingAndPongBinaryExtensionsBypassBlockedDispatchThread() throws Exception {
    DispatchThreadContext dispatchContext = new DispatchThreadContext();
    XMPPReceiver receiver = newReceiver(dispatchContext);

    CountDownLatch dispatchBlocked = new CountDownLatch(1);
    CountDownLatch releaseDispatch = new CountDownLatch(1);
    AtomicReference<Thread> dispatchThreadRef = new AtomicReference<>();

    CountDownLatch pingReceived = new CountDownLatch(1);
    CountDownLatch pongReceived = new CountDownLatch(1);
    AtomicReference<Packet> pingPacketRef = new AtomicReference<>();
    AtomicReference<Packet> pongPacketRef = new AtomicReference<>();
    AtomicReference<Thread> pingThreadRef = new AtomicReference<>();

    receiver.addPacketListener(
        packet -> {
          pingThreadRef.set(Thread.currentThread());
          pingPacketRef.set(packet);
          pingReceived.countDown();
        },
        PingExtension.PROVIDER.getPacketFilter(SESSION_ID));
    receiver.addPacketListener(
        packet -> {
          pongPacketRef.set(packet);
          pongReceived.countDown();
        },
        PongExtension.PROVIDER.getPacketFilter(SESSION_ID));

    try {
      dispatchContext.executeAsDispatch(
          () -> {
            dispatchThreadRef.set(Thread.currentThread());
            dispatchBlocked.countDown();
            try {
              releaseDispatch.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
              Thread.currentThread().interrupt();
            }
          });
      assertTrue(dispatchBlocked.await(2, TimeUnit.SECONDS));

      receiver.receive(
          binaryExtension(
              PingExtension.PROVIDER.getNamespace(),
              PingExtension.PROVIDER.getElementName(),
              PingExtension.PROVIDER.create(new PingExtension(SESSION_ID))));
      receiver.receive(
          binaryExtension(
              PongExtension.PROVIDER.getNamespace(),
              PongExtension.PROVIDER.getElementName(),
              PongExtension.PROVIDER.create(new PongExtension(SESSION_ID))));

      assertTrue(
          "Binary PingExtension should dispatch while DispatchThreadContext is blocked",
          pingReceived.await(2, TimeUnit.SECONDS));
      assertTrue(
          "Binary PongExtension should dispatch while DispatchThreadContext is blocked",
          pongReceived.await(2, TimeUnit.SECONDS));
      assertEquals(SENDER.getRAW(), pingPacketRef.get().getFrom());
      assertEquals(SENDER.getRAW(), pongPacketRef.get().getFrom());
      assertNotEquals(dispatchThreadRef.get(), pingThreadRef.get());
    } finally {
      releaseDispatch.countDown();
      receiver.dispose();
      dispatchContext.dispose();
    }
  }
}
