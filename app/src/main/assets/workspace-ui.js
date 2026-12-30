'use strict';
// Native project workspace views. All tool results are rendered as text, never generated HTML.
let localReady=false,localMessage='Local runtime not connected',localTrust=false,workBackend='';
const localRequests=new Map();
function requestLocal(kind,project='',job='',path='',callback){
 const ticket=id();localRequests.set(ticket,callback);
 try{bridge.localData(ticket,kind,project,job,path)}catch{localRequests.delete(ticket);callback(null)}
 setTimeout(()=>{if(localRequests.has(ticket)){localRequests.delete(ticket);callback(null)}},15000)
}
function localEvent(e){
 if(e.kind==='local_status'){localReady=!!e.ready;localMessage=plain(e.content,160);resize();return true}
 if(e.kind==='local_notice'){notify(plain(e.content,200));return true}
 if(e.kind==='local_data'){const cb=localRequests.get(e.id);localRequests.delete(e.id);if(cb){let data=null;try{if(e.ready)data=JSON.parse(e.content)}catch{}cb(data)}return true}
 return false
}
function selectedProject(c=chat()){return c?.localProject||c?.id||''}
function workspaceAvailable(){return localReady||workspaceReady}
function showLocalConnection(){
 const s=openSheet('Local workspace');
 s.append(el('p','',localMessage),el('p','','Projects, job history, code and build output stay in Termux. The model can read, write and verify files inside a selected project. GitHub is optional.'));
 s.append(button(localReady?'Projects & tasks':'Connect local runtime','primary',()=>{if(localReady)workspaceHub();else{closeSheet();try{bridge.localConnect()}catch{notify('Local runtime unavailable')}}}));
 if(localReady)s.append(button('Reconnect runtime','secondary',()=>{closeSheet();bridge.localConnect()}),button('Disconnect local runtime','secondary',()=>{bridge.localDisconnect();closeSheet()}));
 s.append(el('p','','Start the bundled workspace_server.py in Termux on port 18090. Keep the bearer token private.'),button('GitHub workspace','secondary',githubWorkspaceSheet));
}
function localPermission(onApproved){
 const s=openSheet('Allow workspace access?');
 s.append(el('p','','Allow this conversation to edit its local project and run static checks. Files and tasks remain on your phone.'));
 const l=el('label','gen-check'),box=el('input');box.type='checkbox';l.append(box,el('span','','Allow trusted project build/test commands (separate native confirmation required).'));s.append(l);
 s.append(el('p','','Code execution uses Termux permissions, not an OS sandbox. Only allow it for a trusted project.'));
 s.append(button('Enable Work','primary',()=>{workMode=true;workBackend='local';localTrust=box.checked;closeSheet();resize();if(typeof onApproved==='function')onApproved()}),button('Cancel','secondary',closeSheet));
}
function workspaceHub(tab='projects',project='',job=''){
 if(!localReady){showLocalConnection();return}
 const names={projects:'Projects',jobs:'Tasks',files:'Files',job:'Activity',diff:'Changes'};
 const s=openSheet('Projects & tasks'),nav=el('div','workspace-tabs');
 for(const [k,label] of Object.entries(names)){
  if(['files','diff','job'].includes(k)&&!project&&!job)continue;
  nav.append(button(label,'secondary'+(k===tab?' selected':''),()=>workspaceHub(k,project,job)));
 }
 s.append(nav);const body=el('div','workspace-view');body.append(el('p','','Loading…'));s.append(body);
 const current=()=>!$('sheet-overlay').hidden&&body.isConnected;
 requestLocal(tab,project,job,'',data=>{
  if(!current())return;body.replaceChildren();
  if(!data){body.append(el('p','','Could not retrieve the local workspace. Check Termux.'),button('Retry','secondary',()=>workspaceHub(tab,project,job)));return}
  if(tab==='projects'){
   if(!data.projects?.length)body.append(el('p','','No local projects yet. Ask Local Chat to build a project.'));
   for(const p of arr(data.projects,100)){
    const c=el('div','workspace-item');c.append(el('strong','',plain(p.title,100)),el('small','',plain(p.id,100)));
    const actions=el('div','workspace-tabs');actions.append(button('Use project','primary',()=>{
     if(active){notify('Wait for the current task.');return}
     let conv=chat();if(!conv)conv=makeChat(p.title);conv.localProject=p.id;persist();closeSheet();closeSide();render();notify('Project selected');input.focus();
    }),button('Files','secondary',()=>workspaceHub('files',p.id)),button('Tasks','secondary',()=>workspaceHub('jobs',p.id)),button('Preview','secondary',()=>bridge.localPreview(p.id)));
    c.append(actions);body.append(c)
   }
  }else if(tab==='jobs'){
   if(!data.jobs?.length)body.append(el('p','','No recorded tasks.'));
   for(const j of arr(data.jobs,30)){
    const c=el('div','workspace-item');c.append(el('strong','',plain(j.goal,180)),el('small','',plain(j.status,30)+' · '+j.steps+' steps'));
    c.append(button('View activity','secondary',()=>workspaceHub('job',j.project,j.id)));body.append(c)
   }
  }else if(tab==='files'){
   body.append(el('p','',project),button('Preview project','primary',()=>bridge.localPreview(project)));
   if(!data.files?.length)body.append(el('p','','No files in this project.'));
   for(const f of arr(data.files,240)){const b=button(plain(f.path,230)+' · '+f.bytes+' B','file-row',()=>showProjectFile(project,f.path));body.append(b)}
  }else if(tab==='job'){
   const j=data;body.append(el('strong','',plain(j.goal,300)),el('p','',plain(j.status,30)+' · '+j.steps+' steps'));
   if(j.plan?.length){const l=el('ol');for(const item of arr(j.plan,8))l.append(el('li','',plain(item,180)));body.append(l)}
   if(j.summary)body.append(el('p','workspace-log',plain(j.summary,3000)));
   const actions=el('div','workspace-tabs');
   actions.append(button('Refresh','secondary',()=>workspaceHub('job',j.project,j.id)),button('Files','secondary',()=>workspaceHub('files',j.project,j.id)),button('Changes','secondary',()=>workspaceHub('diff',j.project,j.id)));
   if(j.status==='approval'&&j.approval){const info=el('div','workspace-item');info.append(el('strong','','Command needs approval'),el('p','',plain(j.approval.purpose,200)),el('pre','workspace-log',JSON.stringify(j.approval.argv,null,2)),el('small','','Runs with Termux permissions, not an OS sandbox.'));info.append(button('Approve exact command','primary',()=>bridge.localApprove(j.id,true)),button('Decline command','danger',()=>bridge.localApprove(j.id,false)));body.append(info)}
   if(['paused','blocked','cancelled','failed'].includes(j.status))actions.append(button('Resume task','primary',()=>resumeLocal(j)));
   if(['running','queued','cancelling'].includes(j.status))actions.append(button('Request stop','danger',()=>bridge.localStop(j.id)));
   body.append(actions);
   for(const ev of arr(j.events,120)){const d=ev.detail||{};const item=el('div','workspace-item');item.append(el('strong','',plain(d.tool||ev.kind,60)));const result=d.result;item.append(el('pre','workspace-log',plain(d.error||d.message||(result?JSON.stringify(result,null,2):d.path||d.recipe||''),3000)));body.append(item)}
  }else if(tab==='diff'){
   if(!data.diffs?.length)body.append(el('p','','No current verified file changes.'));
   for(const d of arr(data.diffs,25)){const card=el('div','workspace-item');card.append(el('strong','',plain(d.path,200)),el('pre','workspace-log',plain(d.diff,8000)));body.append(card)}
  }
 });
}
function showProjectFile(project,path){
 const s=openSheet('Project file');s.append(el('strong','',path),button('Back to files','secondary',()=>workspaceHub('files',project)));
 const body=el('div','workspace-view');body.append(el('p','','Reading…'));s.append(body);
 requestLocal('read',project,'',path,data=>{
  if(!body.isConnected)return;body.replaceChildren();
  if(!data){body.append(el('p','','File unavailable or protected.'));return}
  body.append(el('small','','Showing first '+Math.min(data.lines,180)+' of '+data.lines+' lines'),el('pre','workspace-log',data.content),button('Copy shown text','secondary',()=>copy(data.content)));
 });
}
function resumeLocal(j){
 if(active){notify('Wait for the current request.');return}
 let c=chat();if(!c)c=makeChat(j.goal);c.localProject=j.project;
 const source={id:id(),role:'user',content:'Resume local task: '+plain(j.goal,300),ui:{}};c.messages.push(source);
 const reply={id:id(),role:'assistant',content:'',ui:{},mode:'off',effort:prefs.effort,work:true,localJob:j.id,localProject:j.project,workActivity:[]};
 c.messages.push(reply);active={id:id(),reply,c,element:null,lastSave:now(),pending:false,thinkingAt:null,timer:null,history:[],choice:prefs.model,webStage:null,webPages:[],webLinks:[]};
 closeSheet();closeSide();
 inner.replaceChildren();for(let i=0;i<c.messages.length;i++){const node=row(c.messages[i],i);if(c.messages[i]===reply)active.element=node}
 updateHeader();renderHistory();pin(true);const a=active;a.timer=setInterval(()=>updateThinkingDisplay(a),100);persist();resize();
 try{bridge.localResume(a.id,j.id,!!j.trusted)}catch{finish('Could not resume the task.',true)}
}
