"""Run with Python Playwright and Chromium. Tests the UI with a mocked native Ollama bridge."""
import json, pathlib, sys, os
from playwright.sync_api import sync_playwright
ROOT=pathlib.Path(__file__).resolve().parents[1]
HTML=ROOT/'app/src/main/assets/index.html'
from ui_fixture import ui_url
URL=ui_url()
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
    assert page.get_by_text('Preparing…',exact=True).is_visible() or page.get_by_text('Responding…',exact=True).is_visible()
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
    browser=p.chromium.launch(executable_path=os.environ.get('CHROMIUM'),headless=True,args=['--no-sandbox'])
    ctx=browser.new_context(viewport={'width':393,'height':852},device_scale_factor=1,is_mobile=True,has_touch=True)
    ctx.add_init_script("""window.requests=[];window.copies=[];window.browserCalls=[];window.AndroidLocalChat={routeTask(q,image,project){return !image&&(q==='Make index.html'||q==='Build a website for Esquire'||(project&&q==='Give me a preview link'))?'workspace':'normal'},theme(){},status(){window.nativeEvent?.(JSON.stringify({kind:'status',ready:true}))},chat(id,history,mode,effort,evidence,choice,image){window.requests.push({id,history:JSON.parse(history),mode,effort,evidence,image})},research(id,query){window.browserCalls.push({id,query,action:"research"});if(!query.includes('time in Pakistan')&&!query.includes('vorlen.co.uk')&&!query.startsWith('Check web')&&!query.startsWith('Check visual'))window.nativeEvent({kind:'browser_local',id})},browserChoose(id,query,links){window.browserCalls.push({id,query,links:JSON.parse(links),action:"choose"})},browserFollow(id,index){window.browserCalls.push({id,index,action:"follow"})},browserShow(){window.browserCalls.push({action:"show"})},browserPreview(url){window.browserCalls.push({url,action:"preview"})},browserCancel(id){window.browserCalls.push({id,action:"cancel"});window.nativeEvent(JSON.stringify({kind:"cancelled",id,ready:true}))},cancel(id){window.nativeEvent(JSON.stringify({kind:'cancelled',id,ready:true}))},copy(x){window.copies.push(x)},openTermux(){}};""")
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
    page.wait_for_timeout(450)
    assert page.locator('.think-clock').is_visible()
    assert float(page.locator('.think-clock').inner_text().rstrip('s'))>0
    page.screenshot(path=str(SCREENS/'local-chat-thinking-live.png'))
    event(page,'answer','0.6')
    calc={'type':'calculator','title':'Recruitment fee','a':{'label':'Annual salary','value':54000},'b':{'label':'Fee %','value':15,'min':0,'max':30,'step':0.5},'op':'percent','prefix':'£'}
    # During streaming, partial GenUI JSON is never shown.
    event(page,'token','Here is the fee calculator.\n'+ui(calc)[:56]);page.wait_for_timeout(80)
    assert page.get_by_text('Creating interactive component…').is_visible()
    assert not page.get_by_text('"type": "calculator"',exact=False).count()
    event(page,'token',ui(calc)[56:]);page.wait_for_timeout(80)
    event(page,'done',json.dumps({'tokens':120,'duration':10,'reason':'stop','thought':True,'thinkingSeconds':0.6,'prepareSeconds':0.2,'answerSeconds':0.8,'totalSeconds':1.6,'effort':'balanced'}))
    page.get_by_role('button',name='Thought for 0.6s; view response details',exact=True).click()
    assert page.get_by_role('dialog',name='Response details').is_visible()
    assert page.locator('#sheet').get_by_text('1.6s',exact=True).is_visible()
    page.screenshot(path=str(SCREENS/'local-chat-thinking-details.png'))
    page.get_by_role('button',name='Close dialog').click()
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
    # The generated tree shares state across nested controls and derived calculations.
    ref=lambda k: {'ref':k}
    composed={'type':'ui','title':'Flexible fee workspace','state':{'salary':54000,'rate':15,'discount':False,'client':'Example'},'derive':{'fee':['percent',ref('salary'),ref('rate')],'total':['if',ref('discount'),['mul',ref('fee'),0.8],ref('fee')]},'children':[
        {'type':'grid','columns':2,'children':[{'type':'number','label':'Annual salary','bind':'salary'},{'type':'number','label':'Fee rate','bind':'rate'}]},
        {'type':'slider','label':'Adjust fee rate','bind':'rate','min':0,'max':30,'step':0.5},
        {'type':'toggle','label':'Apply 20% discount','bind':'discount'},
        {'type':'card','children':[{'type':'metric','label':'Final fee','value':ref('total'),'format':'currency','currency':'GBP'},{'type':'badge','text':'Discount applied','when':ref('discount')}]},
        {'type':'table','columns':['Client','Fee'],'rows':[[ref('client'),ref('total')]]},
        {'type':'chart','items':[{'label':'Original fee','value':ref('fee')},{'label':'Final fee','value':ref('total')}]},
        {'type':'textInput','label':'Client name','bind':'client'},
        {'type':'button','label':'Set rate to 10%','action':{'type':'set','key':'rate','value':10}},
        {'type':'button','label':'Reset workspace','action':{'type':'reset'}},
        {'type':'button','label':'Send workspace','action':{'type':'submit','keys':['client','rate','total']}}]}
    fake_response(page,'Create an interactive fee workspace',ui(composed))
    ws=page.get_by_role('region',name='Flexible fee workspace',exact=True)
    assert ws.locator('output').inner_text()=='£8,100.00'
    assert not ws.get_by_text('Discount applied',exact=True).is_visible()
    ws.get_by_label('Fee rate',exact=True).fill('12.5')
    assert ws.get_by_label('Adjust fee rate',exact=True).input_value()=='12.5'
    assert ws.locator('output').inner_text()=='£6,750.00'
    ws.get_by_label('Apply 20% discount',exact=True).check()
    assert ws.locator('output').inner_text()=='£5,400.00'
    assert ws.get_by_text('Discount applied',exact=True).is_visible()
    assert ws.locator('tbody td').all_inner_texts()==['Example','5,400']
    assert ws.locator('.chart-bar').last.evaluate('(n)=>n.style.width')=='80%'
    ws.get_by_label('Client name',exact=True).fill('North Logistics')
    page.reload();page.wait_for_selector('#status:text("On device")')
    assert ws.get_by_label('Apply 20% discount',exact=True).is_checked()
    assert ws.get_by_label('Client name',exact=True).input_value()=='North Logistics'
    assert ws.locator('output').inner_text()=='£5,400.00'
    ws.get_by_role('button',name='Set rate to 10%',exact=True).click()
    assert ws.get_by_label('Fee rate',exact=True).input_value()=='10'
    assert ws.locator('output').inner_text()=='£4,320.00'
    ws.get_by_role('button',name='Reset workspace',exact=True).click()
    assert ws.locator('output').inner_text()=='£8,100.00'
    assert not ws.get_by_label('Apply 20% discount',exact=True).is_checked()
    ws.get_by_label('Adjust fee rate',exact=True).fill('12.5')
    assert ws.get_by_label('Fee rate',exact=True).input_value()=='12.5'
    ws.get_by_label('Apply 20% discount',exact=True).check()
    ws.get_by_label('Client name',exact=True).fill('North Logistics')
    ws.scroll_into_view_if_needed()
    ws.screenshot(path=str(SCREENS/'local-chat-studio-composed.png'))
    ws.get_by_role('button',name='Send workspace',exact=True).click()
    last=page.evaluate('window.requests.at(-1).history.at(-1).content')
    assert 'client: North Logistics' in last and 'rate: 12.5' in last and 'total: 5,400' in last
    finish(page,'Result received.')
    fake_response(page,'Invalid expressions',ui({'type':'ui','title':'Safe expressions','state':{'n':1},'derive':{'a':ref('b'),'b':ref('a')},'children':[{'type':'metric','label':'Cycle','value':ref('a')},{'type':'metric','label':'Division','value':['div',1,0]},{'type':'metric','label':'Unsupported','value':['eval','alert(1)']},{'type':'text','text':'<script>alert(1)</script>'}]}))
    safe=page.get_by_role('region',name='Safe expressions',exact=True)
    assert safe.locator('output').all_inner_texts()==['—','—','—']
    assert safe.get_by_text('<script>alert(1)</script>',exact=True).count()==1
    fake_response(page,'Invalid node',ui({'type':'ui','title':'Unsafe','children':[{'type':'html','code':'<script>alert(1)</script>'}]}))
    assert page.get_by_text('Interactive component could not be rendered',exact=True).count()==2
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
    # Thinking effort selector; choices persist; Instant sends no-think request mode.
    page.get_by_role('button',name='New conversation',exact=True).click()
    page.locator('#effort').click()
    assert page.get_by_role('slider',name='Thinking effort').input_value()=='2'
    page.get_by_role('slider',name='Thinking effort').fill('3')
    assert page.get_by_role('slider',name='Thinking effort').get_attribute('aria-valuetext')=='Deep'
    page.screenshot(path=str(SCREENS/'local-chat-effort-selector.png'))
    page.get_by_role('button',name='Instant',exact=True).click()
    page.get_by_role('button',name='Done',exact=True).click()
    page.reload();page.wait_for_selector('#status:text("On device")')
    assert page.locator('#effort').inner_text()=='Instant'
    submit(page,'Answer this directly')
    assert page.evaluate('window.requests.at(-1).effort')=='instant'
    assert page.get_by_text('Responding…',exact=True).is_visible()
    assert not page.locator('.think-clock').is_visible()
    event(page,'answer','0')
    event(page,'token','Original direct answer.')
    event(page,'done',json.dumps({'tokens':8,'duration':1,'reason':'stop','thought':False,'thinkingSeconds':0,'prepareSeconds':0.2,'answerSeconds':0.8,'totalSeconds':1.0,'effort':'instant'}))
    page.get_by_role('button',name='Answered directly; view response details',exact=True).wait_for()
    page.get_by_role('button',name='Think longer',exact=True).click()
    assert page.evaluate('window.requests.at(-1).effort')=='deep'
    assert page.evaluate('window.requests.at(-1).history.at(-1).content')=='Answer this directly'
    event(page,'thinking','PRIVATE TRACE MUST NOT APPEAR')
    page.wait_for_timeout(250)
    assert page.get_by_text('Thinking…',exact=True).is_visible()
    assert not page.get_by_text('PRIVATE TRACE MUST NOT APPEAR').count()
    event(page,'answer','0.4')
    event(page,'token','Deeper answer.')
    event(page,'done',json.dumps({'tokens':22,'duration':1.4,'reason':'stop','thought':True,'thinkingSeconds':0.4,'prepareSeconds':0.1,'answerSeconds':1.0,'totalSeconds':1.5,'effort':'deep'}))
    page.get_by_text('Deeper answer.',exact=True).wait_for()
    assert page.locator('#effort').inner_text()=='Instant'
    page.get_by_role('button',name='Open chat history').click()
    page.get_by_role('button',name='Answer this directly',exact=True).click()
    assert page.get_by_text('Original direct answer.',exact=True).is_visible()
    page.locator('#effort').click()
    page.get_by_role('button',name='Quick',exact=True).click()
    page.get_by_role('button',name='Done',exact=True).click()
    submit(page,'Try quick mode')
    assert page.evaluate('window.requests.at(-1).effort')=='quick'
    page.locator('#send').click()
    # Decision events are supplied by the mocked local planner, no web permission UI.
    page.get_by_role('button',name='New conversation',exact=True).click()
    assert not page.locator('#web-mode').count()
    def start_web(question):
        page.locator('#message').fill(question)
        page.locator('#send').click()
        return page.evaluate('window.browserCalls.at(-1).id')
    def be(kind,content=''):
        page.evaluate('([id,kind,content])=>window.nativeEvent(JSON.stringify({id,kind,content,ready:true}))',[bid,kind,content])
    bid=start_web('Check web facts')
    be('browser_search')
    be('browser_sites',json.dumps(['example.org','news.example.com','docs.example.net']))
    assert page.get_by_text('Searching 3 websites',exact=True).is_visible()
    assert page.locator('.site-mark').count()==3
    assert not page.locator('#browser-preview').is_visible()
    page.screenshot(path=str(SCREENS/'research.png'))
    pages=[{'url':'https://example.org/','title':'Report','text':'Test evidence'}]
    be('browser_pages',json.dumps(pages))
    assert 'Test evidence' in page.evaluate('window.requests.at(-1).evidence')
    finish(page,'Example report.')
    assert page.locator('.web-source').count()==1
    bid=start_web('Check visual layout')
    be('browser_visibility','shown')
    be('browser_live','example.org')
    assert page.locator('.live-card').is_visible()
    page.screenshot(path=str(SCREENS/'live.png'))
    be('browser_handoff')
    assert page.get_by_text('Waiting for sign-in',exact=True).is_visible()
    assert not page.locator('.live-thumb img').count()
    pages[0].update({'private':True,'text':'HIDDEN PERSONAL DATA'})
    be('browser_pages',json.dumps(pages))
    finish(page,'Session reviewed.')
    assert 'HIDDEN PERSONAL DATA' not in page.evaluate('JSON.stringify(localStorage)')
    bid=start_web('Check web cancellation')
    page.locator('#send').click()
    assert page.get_by_text('Response stopped.',exact=True).is_visible()
    be('browser_pages',json.dumps(pages))
    assert not page.locator('.web-work').count()
    bid=start_web('Check web errors')
    be('browser_error','Lookup failed')
    assert page.get_by_text('Lookup failed',exact=False).is_visible()
    page.get_by_role('button',name='New conversation',exact=True).click()
    bid=start_web('Can you do a audit on vorlen.co.uk')
    before=page.evaluate('window.requests.length')
    be('browser_audit','vorlen.co.uk')
    be('browser_live','vorlen.co.uk')
    be('browser_pages',json.dumps([{'url':'https://vorlen.co.uk/','title':'Fixture title','audit':{'width':393,'overflow':12,'images':4,'missing':2,'h1':1,'h2':3,'links':14,'schema':1,'heading':'Test page','description':'Test summary','lang':'en','viewport':'width=device-width','canonical':'https://vorlen.co.uk/'}}]))
    assert page.get_by_text('Page audit · vorlen.co.uk',exact=True).is_visible()
    assert '2 of 4 images' in page.locator('.assistant .bubble').last.inner_text()
    assert page.evaluate('window.requests.length')==before
    page.locator('#thread').evaluate('(n)=>n.scrollTop=0')
    page.screenshot(path=str(SCREENS/'audit.png'))
    page.get_by_role('button',name='Retry',exact=True).last.click()
    bid=page.evaluate('window.browserCalls.at(-1).id')
    be('browser_audit','vorlen.co.uk')
    be('browser_error','The website returned HTTP 403.')
    assert page.get_by_text('The website returned HTTP 403.',exact=True).is_visible()
    assert page.evaluate('window.requests.length')==before
    bid=start_web('What is the time in Pakistan right now')
    be('browser_clock_start','Asia/Karachi')
    assert page.get_by_text('Checking the time online…',exact=True).is_visible()
    be('browser_clock',json.dumps({'epoch':0,'zone':'Asia/Karachi','verified':True,'title':'Verified time','url':'https://www.timeanddate.com/worldclock/pakistan/karachi'}))
    assert '05:00 in Pakistan' in page.locator('.assistant .bubble').last.inner_text()
    assert page.evaluate('window.requests.length')==before
    page.get_by_role('button',name='Refresh',exact=True).click()
    bid=page.evaluate('window.browserCalls.at(-1).id')
    be('browser_clock',json.dumps({'epoch':0,'zone':'Asia/Karachi','verified':False}))
    assert 'Using the phone clock' in page.locator('.assistant .bubble').last.inner_text()
    page.evaluate("window.nativeEvent({kind:'status',ready:false,content:'Ollama slow to respond'})")
    assert 'Rechecking' in page.locator('#status').inner_text()
    page.evaluate("window.nativeEvent({kind:'status',ready:true})")
    assert 'On device' in page.locator('#status').inner_text()
    # Theme and mobile overflow.
    page.locator('#model').click()
    page.get_by_role('button',name='Dark',exact=True).click()
    assert page.locator('html').get_attribute('data-theme')=='dark'
    page.get_by_role('button',name='Close dialog').click()
    assert page.evaluate('document.documentElement.scrollWidth <= innerWidth')
    # Execute the native fixed extraction script in Chromium against real DOM fixtures.
    java=(ROOT/'app/src/main/java/uk/co/localchat/mobile/PublicBrowser.java').read_text()
    extract=java.split('String script="',1)[1].split('";',1)[0]
    fixture=ctx.new_page()
    fixture.set_content('<script type="application/ld+json">{}</script><main><h1>Mobile dashboard</h1><p>Page content</p><form><input value="DO_NOT_SHARE"><button>FORM_PRIVATE</button></form><span hidden>HIDDEN_TEXT</span></main>')
    result=json.loads(fixture.evaluate(extract))
    assert 'Mobile dashboard' in result['text'] and 'Viewport' in result['text']
    assert all(x not in result['text'] for x in ['DO_NOT_SHARE','FORM_PRIVATE','HIDDEN_TEXT'])
    assert result['audit']['schema']==1 and result['audit']['h1']==1 and result['audit']['heading']=='Mobile dashboard'
    fixture.set_content('<form><input type="password" value="secret"></form>')
    assert json.loads(fixture.evaluate(extract))=={'wall':True}
    fixture.close()
    page.evaluate("prefs.ui='auto'")
    page.evaluate("""() => {
      closeSheet(); newChat(); window.nativeEvent({kind:'status',ready:true,content:'multi'});
      window.AndroidLocalChat.pick=t=>window.nativeEvent({kind:'picked',ready:true,id:t,content:JSON.stringify({thumbnail:'eA==',key:'test-image',text:true})});
      window.AndroidLocalChat.chat=(...args)=>window.imageCall=args;
      window.browserCalls=[];
    }""")
    page.locator('#attach').click()
    assert page.locator('#draft').is_visible()
    page.locator('#message').fill('Make this interactive component in chat')
    page.locator('#send').click()
    assert page.evaluate("window.imageCall[6]==='test-image' && !window.browserCalls.length")
    page.evaluate("window.nativeEvent({kind:'image_stage',id:window.imageCall[0],content:'Preparing image inspection…'})")
    page.wait_for_timeout(250)
    assert page.locator('.thinking-text').last.inner_text()=='Preparing image inspection…'
    page.evaluate("window.nativeEvent({kind:'model',id:window.imageCall[0],content:'Qwen3-VL'})")
    page.wait_for_timeout(250)
    assert page.locator('.thinking-text').last.inner_text()=='Inspecting image…'
    page.evaluate("window.nativeEvent({kind:'model',id:window.imageCall[0],content:'Qwen3-VL → LiquidAI'})")
    assert page.locator('.model-name').last.inner_text()=='Qwen3-VL → LiquidAI'
    assert page.evaluate("!JSON.stringify(localStorage).includes('eA==')")
    page.screenshot(path=str(SCREENS/'image-routing.png'))
    page.evaluate("""window.nativeEvent({kind:'component',id:window.imageCall[0],content:JSON.stringify({type:'effort',title:'Thinking effort',value:2})})""")
    dial=page.locator('.effort-preview')
    assert dial.locator('strong').inner_text()=='Balanced'
    page.screenshot(path=str(SCREENS/'thinking-control.png'))
    dial.get_by_text('Deep',exact=True).click()
    assert dial.locator('input').input_value()=='3'
    dial.get_by_text('Apply to chat').click()
    assert page.locator('#effort').inner_text()=='Deep'
    # Correction automatically reuses the previous attachment, not the text-only route.
    page.locator('#message').fill('The image had a slider not check boxes')
    page.locator('#send').click()
    assert page.evaluate("window.imageCall[6]==='test-image' && !window.browserCalls.length")
    # Normal screenshot creation can stream HTML, rather than being forced into GenUI.
    code='Here is an implementation.\n'+FENCE+'html\n<input type="range" min="1" max="5" value="3">\n'+FENCE
    page.evaluate("(text)=>window.nativeEvent({kind:'token',id:window.imageCall[0],content:text})",code)
    page.evaluate("window.nativeEvent({kind:'done',id:window.imageCall[0],content:JSON.stringify({tokens:40,duration:3,reason:'stop'})})")
    page.wait_for_timeout(100)
    assert page.locator('article.assistant').last.locator('pre').inner_text().find('type="range"')>=0
    assert page.locator('article.assistant').last.locator('.genui').count()==0
    page.locator('#message').fill('Create the slider from the image in chat')
    page.locator('#send').click()
    assert page.evaluate("window.imageCall[6]==='test-image' && !window.browserCalls.length")
    page.evaluate("""window.nativeEvent({kind:'component',id:window.imageCall[0],content:JSON.stringify({type:'slider',title:'Level',min:1,max:5,value:3,positions:5})})""")
    slider=page.locator('.genui').last
    assert slider.locator('input[type=range]').input_value()=='3'
    assert slider.locator('input[type=checkbox]').count()==0
    assert slider.locator('.discrete-stops button').count()==5
    slider.get_by_role('button',name='Position 5',exact=True).click()
    assert slider.locator('input[type=range]').input_value()=='5'
    assert slider.locator('output').inner_text()=='Position 5 of 5'
    page.screenshot(path=str(SCREENS/'image-slider-correction.png'))
    assert page.evaluate("imageForTurn({messages:[{role:'user',image:'secret'},{role:'user',content:'What time is it?'}]},{content:'What time is it?'})===''")
    assert page.evaluate("""()=>{const p='The text is the primary component, and the slider and keyboard are secondary components.';return repeatedProse(p+'\\n\\n'+p)>0 && repeatedProse(p)<0}""")
    # Workspace consent and real activity events (mocked transport).
    page.get_by_role('button',name='New conversation',exact=True).click()
    page.evaluate("""window.workspaceCalls=[];AndroidLocalChat.chat=(id,history,mode,effort,evidence,choice,image)=>requests.push({id,history:JSON.parse(history),mode,effort,evidence,image});AndroidLocalChat.status=()=>window.nativeEvent({kind:'status',ready:true,content:'multi'});AndroidLocalChat.work=(id,chat,history)=>workspaceCalls.push({id,chat,history:JSON.parse(history)});
      AndroidLocalChat.openWorkspaceLink=url=>workspaceCalls.push({url}); AndroidLocalChat.openWorkspacePreview=(chat,revision)=>workspaceCalls.push({preview:chat,revision});
      window.nativeEvent({kind:'status',ready:true,content:'multi'});
      window.nativeEvent({kind:'workspace_status',ready:true,content:'Connected to private workspace'});""")
    page.locator('#work-mode').click()
    page.get_by_role('button',name='Enable Work',exact=True).click()
    assert page.locator('#work-mode').get_attribute('aria-pressed')=='true'
    page.locator('#message').fill('Make index.html')
    page.locator('#send').click()
    assert page.evaluate('workspaceCalls.length')==1
    page.evaluate("""window.nativeEvent({kind:'work_activity',id:workspaceCalls[0].id,content:JSON.stringify({title:'Editing work branch',detail:'index.html',status:'running',url:''})});
      window.nativeEvent({kind:'work_activity',id:workspaceCalls[0].id,content:JSON.stringify({title:'Editing work branch',detail:'index.html',status:'success',url:'https://github.com/jefferygo0o/ChatApp-Workspace/tree/work/lc-test'})});
      window.nativeEvent({kind:'work_activity',id:workspaceCalls[0].id,content:JSON.stringify({title:'Website preview ready',detail:'Private static preview',status:'success',url:'preview:'+'a'.repeat(40)})});
      window.nativeEvent({kind:'token',id:workspaceCalls[0].id,content:'Committed index.html.'});
      window.nativeEvent({kind:'done',id:workspaceCalls[0].id,content:'{}'});""")
    assert page.get_by_text('Editing work branch',exact=True).count()==1
    page.get_by_role('button',name='Open ↗').click()
    assert 'ChatApp-Workspace' in page.evaluate('workspaceCalls.at(-1).url')
    page.get_by_role('button',name='Preview',exact=True).click()
    assert page.evaluate("workspaceCalls.at(-1).revision === 'a'.repeat(40) && workspaceCalls.at(-1).preview===workspaceCalls[0].chat")
    assert page.get_by_role('button',name='Retry',exact=True).count()==0
    page.screenshot(path=str(SCREENS/'workspace-activity.png'))
    # The actual user regression: permission stays on but public browsing wins.
    assert page.locator('#attach').is_visible()
    assert page.locator('#effort').is_visible()
    assert page.locator('#mode').is_visible()
    page.locator('#message').fill('Can you have a look at vorlen.co.uk')
    page.locator('#send').click()
    assert page.evaluate("browserCalls.at(-1).query === 'Can you have a look at vorlen.co.uk'")
    assert page.evaluate('workspaceCalls.filter(x=>x.history).length')==1
    page.evaluate("""window.nativeEvent({kind:'browser_live',id:browserCalls.at(-1).id,content:'vorlen.co.uk'});""")
    assert page.locator('.live-card').last.is_visible()
    page.evaluate("""window.nativeEvent({kind:'browser_pages',id:browserCalls.at(-1).id,content:JSON.stringify([{url:'https://vorlen.co.uk/',title:'Vorlen',text:'Permanent recruitment agency'}])});""")
    assert 'Permanent recruitment agency' in page.evaluate('requests.at(-1).evidence')
    finish(page,'I inspected the website. It is a recruitment agency.')
    assert page.locator('#work-mode').get_attribute('aria-pressed')=='true'
    fake_response(page,'Hello there','Hello! How can I help?')
    assert page.evaluate('workspaceCalls.filter(x=>x.history).length')==1
    page.locator('#attach').click()
    page.locator('#message').fill('What is in this picture?')
    page.locator('#send').click()
    assert page.evaluate("requests.at(-1).image==='test-image'")
    assert page.evaluate('workspaceCalls.filter(x=>x.history).length')==1
    finish(page,'The image contains a test fixture.')

    page.locator('#work-mode').click()
    page.locator('#message').fill('Build a website for Esquire')
    page.locator('#send').click()
    assert page.get_by_text('Allow workspace access?',exact=True).is_visible()
    assert page.evaluate('workspaceCalls.filter(x=>x.history).length')==1
    page.get_by_role('button',name='Enable Work',exact=True).click()
    assert page.evaluate('workspaceCalls.filter(x=>x.history).length')==2
    page.evaluate("""window.nativeEvent({kind:'token',id:workspaceCalls.at(-1).id,content:'Verified result.'});window.nativeEvent({kind:'done',id:workspaceCalls.at(-1).id,content:'{}'});""")

    page.reload()
    assert page.get_by_text('Editing work branch',exact=True).count()==1
    assert page.locator('#work-mode').get_attribute('aria-pressed')=='false'
    # Media requests route directly to native, without web research or workspace.
    page.get_by_role('button',name='New conversation',exact=True).click()
    page.evaluate("""window.mediaCalls=[];
      AndroidLocalChat.routeMedia=(q,attached)=>attached?'':q.startsWith('Generate a video')?'video':q.startsWith('Generate an image')?'image':'';
      AndroidLocalChat.generateMedia=(id,kind,prompt)=>mediaCalls.push({id,kind,prompt});
      AndroidLocalChat.mediaPlay=id=>mediaCalls.push({play:id});
      AndroidLocalChat.mediaSave=(kind,id)=>mediaCalls.push({save:id,kind});
      AndroidLocalChat.mediaImage=()=> 'data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAAB';
      window.nativeEvent({kind:'media_status',ready:true,content:'Image and video preview ready'});""")
    before=page.evaluate('browserCalls.length')
    page.locator('#message').fill('Generate a video of a red balloon')
    page.locator('#send').click()
    assert page.evaluate("mediaCalls.at(-1).kind==='video'")
    assert page.evaluate('browserCalls.length')==before
    page.get_by_text('Generating video preview…',exact=True).wait_for()
    page.evaluate("""const m=mediaCalls.at(-1);window.nativeEvent({kind:'media_result',id:m.id,content:JSON.stringify({id:m.id,type:'video',width:128,height:128,frames:5,seconds:136.7})});""")
    page.get_by_role('button',name='Play video preview').click()
    assert page.evaluate('!!mediaCalls.at(-1).play')
    page.get_by_role('button',name='Save video').click()
    assert page.evaluate("mediaCalls.at(-1).kind==='video'")
    page.reload()
    page.get_by_text('Your local AI video preview is ready.').wait_for()
    assert page.get_by_role('button',name='Play video preview').count()==1
    assert not errors,errors
    browser.close()
    print('PASS: live thinking timer, detailed metrics, effort slider, think-longer branching, automatic web orchestration, link selection, sources, stop/error handling, thinking privacy, stream, eight legacy component types, nested compositions, shared state, derived values, conditions, safe actions, form/choice action, calculator, persistence, history, Markdown, injection safety, mode, cancellation and theme')
if __name__=='__main__':test()
