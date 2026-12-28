"""Opt-in dashboard smoke check for a public page using the Android extraction script."""
import sys,json,pathlib
from playwright.sync_api import sync_playwright
root=pathlib.Path(__file__).resolve().parents[1]
extract=(root/'app/src/main/java/uk/co/localchat/mobile/PublicBrowser.java').read_text().split('String script="',1)[1].split('";',1)[0]
with sync_playwright() as pw:
    browser=pw.chromium.launch()
    page=browser.new_page(viewport={'width':393,'height':852},is_mobile=True,has_touch=True)
    result=page.goto(sys.argv[1],wait_until='domcontentloaded',timeout=25000)
    assert result and result.ok, result.status
    page.wait_for_timeout(2000)
    data=json.loads(page.evaluate(extract))
    assert data.get('readable',0)>0 and 'audit' in data
    print('Live rendered DOM measurements',json.dumps(data['audit'],ensure_ascii=True))
    browser.close()
