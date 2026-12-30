package saros.lsp.service;

import org.apache.log4j.Logger;
import org.eclipse.lsp4j.DidChangeTextDocumentParams;
import org.eclipse.lsp4j.DidCloseTextDocumentParams;
import org.eclipse.lsp4j.DidOpenTextDocumentParams;
import org.eclipse.lsp4j.DidSaveTextDocumentParams;
import org.eclipse.lsp4j.TextDocumentContentChangeEvent;
import org.eclipse.lsp4j.services.TextDocumentService;
import saros.lsp.protocol.SarosProtocol.EditorEditParams;
import saros.lsp.protocol.SarosProtocol.EditorOpenParams;
import saros.lsp.protocol.SarosProtocol.EditorUriParams;
import saros.lsp.protocol.SarosProtocol.Position;
import saros.lsp.protocol.SarosProtocol.Range;

/**
 * Standard LSP {@link TextDocumentService} implementation forwarding document open/change/close
 * events into {@link SarosRpcService} when applicable.
 */
public class LspTextDocumentService implements TextDocumentService {

  private static final Logger log = Logger.getLogger(LspTextDocumentService.class);

  private final SarosRpcService rpcService;

  public LspTextDocumentService(SarosRpcService rpcService) {
    this.rpcService = rpcService;
  }

  @Override
  public void didOpen(DidOpenTextDocumentParams params) {
    if (params == null || params.getTextDocument() == null) {
      return;
    }
    EditorOpenParams open = new EditorOpenParams();
    open.uri = params.getTextDocument().getUri();
    open.text = params.getTextDocument().getText();
    rpcService.editorOpen(open);
  }

  @Override
  public void didChange(DidChangeTextDocumentParams params) {
    if (params == null
        || params.getTextDocument() == null
        || params.getContentChanges() == null) {
      return;
    }
    String uri = params.getTextDocument().getUri();
    for (TextDocumentContentChangeEvent change : params.getContentChanges()) {
      if (change.getRange() == null) {
        continue;
      }
      EditorEditParams edit = new EditorEditParams();
      edit.uri = uri;
      edit.text = change.getText();
      edit.range =
          new Range(
              new Position(
                  change.getRange().getStart().getLine(),
                  change.getRange().getStart().getCharacter()),
              new Position(
                  change.getRange().getEnd().getLine(),
                  change.getRange().getEnd().getCharacter()));
      rpcService.editorEdit(edit);
    }
  }

  @Override
  public void didClose(DidCloseTextDocumentParams params) {
    if (params == null || params.getTextDocument() == null) {
      return;
    }
    rpcService.editorClose(new EditorUriParams(params.getTextDocument().getUri()));
  }

  @Override
  public void didSave(DidSaveTextDocumentParams params) {
    if (params != null && params.getTextDocument() != null) {
      log.debug("didSave: " + params.getTextDocument().getUri());
    }
  }
}
