"""Run with Python Playwright and Chromium. Tests the UI with a mocked native Ollama bridge."""
import json, pathlib, sys, os
from playwright.sync_api import sync_playwright
ROOT=pathlib.Path(__file__).resolve().parents[1]
HTML=ROOT/'app/src/main/assets/index.html'
URL=HTML.as_uri()
SCREENS=pathlib.Path(os.environ.get('LOCAL_CHAT_SCREENSHOTS','/tmp'))
SCREENS.mkdir(parents=True,exist_ok=True)
FENCE='```'
def ui(x):return FENCE+'genui\n'+json.dumps(x,ensure_ascii=False)+ '\n'+FENCE
def event(page,kind,content='',ready=True):
    page.evaluate("""([kind,content,ready])=>{window.nativeEvent(JSON.stringify({kind,content,ready,id:window.requests.at(-1)?.id||''}))}""",[kind,content,ready])
def submit(page,message):
    page.locator('#message').fill(message)
    page.locator('#send').click()
    page.wait_for_function("window.requests.length>0")
    assert page.get_by_text('Thinking…',exact=True).is_visible()
def finish(page,text):
    event(page,'token',text)
    page.wait_for_timeout(60)
    event(page,'done',json.dumps({'tokens':100,'duration':5,'reason':'stop'}))
    page.wait_for_timeout(50)
def fake_response(page,request,text):
    submit(page,request)
    finish(page,text)
def test():
 with sync_playwright() as p:
    browser=p.chromium.launch(headless=True,args=['--no-sandbox'])
    ctx=browser.new_context(viewport={'width':393,'height':852},device_scale_factor=1,is_mobile=True,has_touch=True)
    ctx.add_init_script("""window.requests=[];window.copies=[];window.AndroidLocalChat={theme(){},status(){window.nativeEvent?.(JSON.stringify({kind:'status',ready:true}))},chat(id,history,mode){window.requests.push({id,history:JSON.parse(history),mode})},cancel(id){window.nativeEvent(JSON.stringify({kind:'cancelled',id,ready:true}))},copy(x){window.copies.push(x)},openTermux(){}};""")
    page=ctx.new_page()
    page.set_default_timeout(10000)
    errors=[]
    page.on('pageerror',lambda e:errors.append(str(e)))
    page.goto(URL)
    page.wait_for_selector('#status:text("On device")')
    assert page.get_by_text('What are we working on?').is_visible()
    page.screenshot(path=str(SCREENS/'local-chat-next-welcome.png'))
    submit(page,'Build a recruitment fee calculator')
    event(page,'thinking','THIS MUST NEVER SHOW')
    assert page.get_by_text('Thinking…',exact=True).is_visible()
    assert not page.get_by_text('THIS MUST NEVER SHOW').count()
    calc={'type':'calculator','title':'Recruitment fee','a':{'label':'Annual salary','value':54000},'b':{'label':'Fee %','value':15,'min':0,'max':30,'step':0.5},'op':'percent','prefix':'£'}
    # During streaming, partial GenUI JSON is never shown.
    event(page,'token','Here is the fee calculator.\n'+ui(calc)[:56]);page.wait_for_timeout(80)
    assert page.get_by_text('Creating interactive component…').is_visible()
    assert not page.get_by_text('"type": "calculator"',exact=False).count()
    event(page,'token',ui(calc)[56:]);page.wait_for_timeout(80)
    event(page,'done','{"tokens":120,"duration":10,"reason":"stop"}')
    page.get_by_text('Recruitment fee',exact=True).wait_for()
    assert page.locator('output').inner_text()=='£8,100'
    page.get_by_label('Fee %',exact=True).first.fill('12.5')
    assert page.locator('output').inner_text()=='£6,750'
    page.screenshot(path=str(SCREENS/'local-chat-next-calculator.png'))
    page.get_by_role('button',name='Use result in chat').click()
    sent=page.evaluate('window.requests.at(-1)')
    assert '£6,750' in sent['history'][-1]['content']
    finish(page,ui({'type':'checklist','title':'Next steps','items':['Write proposal','Call client','Send invoice']}))
    checks=page.locator('.gen-check input')
    checks.first.check()
    assert page.get_by_text('1 of 3 complete').count()==1
    page.reload();page.wait_for_selector('#status:text("On device")')
    assert page.locator('.gen-check input').first.is_checked()
    assert page.locator('output').inner_text()=='£6,750'
    page.get_by_role('button',name='New conversation',exact=True).click()
    assert page.get_by_text('What are we working on?').is_visible()
    page.get_by_role('button',name='Open chat history').click()
    assert page.get_by_role('button',name='Build a recruitment fee calculator',exact=True).is_visible()
    page.screenshot(path=str(SCREENS/'local-chat-next-history.png'))
    page.get_by_role('button',name='Close history').click()
    fake_response(page,'Choose a colour',ui({'type':'choices','title':'Colours','options':['Green','Red']}))
    page.get_by_role('button',name='Green').click()
    page.get_by_role('button',name='Send selection').click()
    assert 'Green' in page.evaluate('window.requests.at(-1).history.at(-1).content')
    finish(page,ui({'type':'form','title':'Project brief','fields':[{'label':'Budget','type':'number','value':20},{'label':'Style','type':'select','options':['Clean','Bold']},{'label':'Email','type':'text','required':True}]}))
    page.get_by_label('Budget',exact=True).fill('100')
    page.get_by_role('combobox',name='Style',exact=True).select_option('Bold')
    page.get_by_label('Email',exact=True).fill('hello@example.com')
    page.get_by_role('button',name='Submit answers').click()
    last=page.evaluate('window.requests.at(-1).history.at(-1).content')
    assert 'Budget: 100' in last and 'Style: Bold' in last
    finish(page,ui({'type':'slider','title':'Adjust value','min':1,'max':10,'step':1,'value':4}))
    assert page.locator('.genui input[type=range]').count()==1
    fake_response(page,'Compare options',ui({'type':'cards','title':'Ideas','items':[{'title':'A','body':'<img src=x onerror=alert(1)>'},{'title':'B','value':'£50'}]})+'\n'+ui({'type':'table','title':'Costs','columns':['Item','Price'],'rows':[['A',20],['B',50]]})+'\n'+ui({'type':'chart','title':'Costs chart','items':[{'label':'A','value':20},{'label':'B','value':50}]}))
    assert page.get_by_text('<img src=x onerror=alert(1)>',exact=True).is_visible()
    assert page.locator('img').count()==0
    assert page.locator('.gen-table table').count()==1
    assert page.locator('.chart-bar').count()==2
    fake_response(page,'Raw UI schema',json.dumps({'title':'Direct data','type':'cards','items':[{'title':'Raw card','body':'Verified'}]}))
    assert page.get_by_text('Raw card',exact=True).is_visible()
    fake_response(page,'Bad component',FENCE+'genui\n{"type":"html","code":"<script>alert(1)</script>"}\n'+FENCE)
    assert page.get_by_text('Interactive component could not be rendered',exact=True).count()==1
    # Markdown formatting and safe code copy.
    fake_response(page,'Show markdown','## Heading\n\n**Bold** text\n\n- Item\n- Item 2\n\n| A | B |\n|---|---|\n| x | y |\n\n'+FENCE+'js\nconsole.log("hi")\n'+FENCE)
    assert page.locator('.bubble h2').last.inner_text()=='Heading'
    assert page.locator('.md-table table').count()==1
    assert page.locator('.code-panel pre').inner_text()=='console.log("hi")'
    # Mode is sent with the normal model request.
    page.locator('#mode').click();page.locator('#sheet .gen-choice').filter(has_text='Respond using text and Markdown only.').click()
    submit(page,'A simple answer')
    assert page.evaluate('window.requests.at(-1).mode')=='off'
    page.locator('#send').click()
    assert page.get_by_text('Response stopped.',exact=True).count()==1
    # Theme and mobile overflow.
    page.locator('#model').click()
    page.get_by_role('button',name='Dark',exact=True).click()
    assert page.locator('html').get_attribute('data-theme')=='dark'
    page.get_by_role('button',name='Close dialog').click()
    assert page.evaluate('document.documentElement.scrollWidth <= innerWidth')
    assert not errors,errors
    browser.close()
    print('PASS: thinking privacy, stream, eight component types, form/choice action, calculator, persistence, history, Markdown, injection safety, mode, cancellation and theme')
if __name__=='__main__':test()
