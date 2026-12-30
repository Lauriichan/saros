package saros.lsp;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.net.Socket;
import org.apache.log4j.Logger;
import org.eclipse.lsp4j.jsonrpc.Launcher;
import saros.lsp.extensions.client.ISarosLanguageClient;
import saros.lsp.log.LanguageClientAppender;

/**
 * Entry point for the Saros LSP server.
 *
 * <p>Supports {@code --stdio} (recommended for VS Code / VSCodium; keeps stdout strictly JSON-RPC)
 * and legacy TCP socket mode ({@code <port>}).
 */
public class SarosLauncher {

  public static void main(String[] args) throws Exception {
    InputStream in;
    OutputStream out;
    Socket socket = null;

    if (args.length == 0 || (args.length == 1 && "--stdio".equals(args[0]))) {
      in = System.in;
      out = System.out;
      // Ensure NO library (Log4j2 StatusLogger, Smack, XStream, etc.) can ever corrupt JSON-RPC stdout.
      System.setOut(new PrintStream(System.err, true));
    } else if (args.length == 1 && args[0].matches("\\d+")) {
      int port = Integer.parseInt(args[0]);
      socket = new Socket("localhost", port);
      in = socket.getInputStream();
      out = socket.getOutputStream();
    } else {
      throw new IllegalArgumentException("Usage: SarosLauncher [--stdio | <port>]");
    }

    // Obtain Logger only after stdout has been redirected to stderr in --stdio mode.
    Logger log = Logger.getLogger(SarosLauncher.class);
    log.info(
        socket == null
            ? "Starting Saros LSP server over stdio"
            : "Starting Saros LSP server on " + socket.getRemoteSocketAddress());

    if (socket != null) {
      Socket finalSocket = socket;
      Runtime.getRuntime()
          .addShutdownHook(
              new Thread(
                  () -> {
                    try {
                      finalSocket.close();
                    } catch (IOException ignored) {
                      // best effort cleanup
                    }
                  }));
    }

    SarosLanguageServer server = new SarosLanguageServer();
    Launcher<ISarosLanguageClient> launcher =
        Launcher.createLauncher(server, ISarosLanguageClient.class, in, out);

    ISarosLanguageClient client = launcher.getRemoteProxy();
    log.addAppender(new LanguageClientAppender(client));
    server.connect(client);

    launcher.startListening().get();
  }
}
