"""Assemble the same bundled offline HTML used by MainActivity without weakening CSP."""
import atexit
import pathlib
import tempfile
ROOT=pathlib.Path(__file__).resolve().parents[1]
_TEMP=tempfile.TemporaryDirectory(prefix='localchat-ui-')
atexit.register(_TEMP.cleanup)
def ui_url():
    assets=ROOT/'app/src/main/assets'
    html=(assets/'index.html').read_text(encoding='utf-8')
    component=(assets/'workspace-ui.js').read_text(encoding='utf-8')
    marker='<script src="workspace-ui.js"></script>'
    if marker not in html:raise AssertionError('Workspace UI module missing')
    target=pathlib.Path(_TEMP.name)/'index.html'
    target.write_text(html.replace(marker,'<script>'+component+'</script>'),encoding='utf-8')
    return target.as_uri()
