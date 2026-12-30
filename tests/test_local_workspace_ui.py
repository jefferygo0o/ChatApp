"""Playwright regression of native workspace routing and local project controls."""
import os,pathlib
from playwright.sync_api import sync_playwright
ROOT=pathlib.Path(__file__).resolve().parents[1]
def test():
 with sync_playwright() as p:
    browser=p.chromium.launch(executable_path=os.environ.get("CHROMIUM"),headless=True,args=["--no-sandbox"])
    ctx=browser.new_context(viewport={"width":393,"height":852},is_mobile=True,has_touch=True)
    ctx.add_init_script("""window.calls=[];window.store={};window.AndroidLocalChat={
       status(){window.nativeEvent({kind:'status',ready:true,content:'multi'})},theme(){},workspaceStatus(){window.nativeEvent({kind:'workspace_status',ready:true,content:'Remote connected'})},
       localStatus(){window.nativeEvent({kind:'local_status',ready:true,content:'Local connected'})},
       routeTask(q){return /build|make|project checks/i.test(q)?'workspace':'normal'},
       routeMedia(){return ''},saveState(k,v){store[k]=v;return true},loadState(k){return store[k]||''},
       localWork(id,project,goal,trusted){calls.push({id,project,goal,trusted});window.nativeEvent({kind:'local_job',id,content:id})},
       work(){calls.push({remote:true})},research(id){window.nativeEvent({kind:'browser_local',id})},chat(id){calls.push({chat:id})},
       localPreview(project){calls.push({preview:project})},localStop(job){calls.push({stop:job})},
       localData(id,kind,project,job,path){let data={};if(kind==='projects')data={projects:[{id:'demo-project',title:'Demo project'}]};if(kind==='files')data={files:[{path:'index.html',bytes:42}]};if(kind==='read')data={path,lines:1,content:'<html>hello</html>'};if(kind==='jobs')data={jobs:[{id:'task1',project:'demo-project',goal:'Build demo',status:'paused',steps:5}]};if(kind==='job')data={id:'task1',project:'demo-project',goal:'Build demo',status:'paused',steps:5,plan:['Build','Test'],events:[],summary:'Review and resume.',trusted:0};if(kind==='diff')data={diffs:[{path:'index.html',diff:'+hello'}]};window.nativeEvent({kind:'local_data',id,ready:true,content:JSON.stringify(data)})}
    };""")
    page=ctx.new_page();errors=[];page.on("pageerror",lambda e:errors.append(str(e)))
    page.goto((ROOT/"app/src/main/assets/index.html").as_uri())
    page.locator('#message').fill("Build a website");page.locator('#send').click()
    assert page.get_by_text("Allow workspace access?",exact=True).is_visible()
    page.get_by_role("button",name="Enable Work",exact=True).click()
    call=page.evaluate("calls[0]")
    assert call["goal"]=="Build a website" and call["trusted"] is False
    assert not call.get("remote")
    page.evaluate("""window.nativeEvent({kind:'work_activity',id:calls[0].id,content:JSON.stringify({title:'Local preview ready',detail:'Verified',status:'success',url:'local-preview:'+calls[0].project})});window.nativeEvent({kind:'token',id:calls[0].id,content:'Verified writes: index.html'});window.nativeEvent({kind:'done',id:calls[0].id,content:'{}'})""")
    page.get_by_role("button",name="Preview",exact=True).click()
    assert page.evaluate("calls.at(-1).preview") == call["project"]
    page.locator("#menu").click();page.locator("#projects").click()
    assert page.get_by_text("Demo project",exact=True).is_visible()
    page.get_by_role("button",name="Files",exact=True).click()
    page.get_by_role("button",name="index.html · 42 B").click()
    assert page.get_by_text("<html>hello</html>",exact=True).is_visible()
    page.get_by_role("button",name="Close dialog").click()
    page.locator("#menu").click();page.locator("#projects").click();page.get_by_role("button",name="Use project").click()
    page.locator('#message').fill("Make another page");page.locator('#send').click()
    assert page.evaluate("calls.at(-1).project")=="demo-project"
    assert not errors,errors
    browser.close()
if __name__=="__main__":test()
