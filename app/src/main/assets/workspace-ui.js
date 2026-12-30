'use strict';
// Native project workspace views. All tool results are rendered as text, never generated HTML.
let localReady=false,localMessage='Local runtime not connected',localTrust=false,workBackend='';
const localRequests=new Map();
function requestLocal(kind,project='',job='',path='',callback){
 const ticket=id();localRequests.set(ticket,callback);
 try{bridge.localData(ticket,kind,project,job,path)}catch{localRequests.delete(ticket);callback(null)}
 setTimeout(()=>{if(localRequests.has(ticket)){localRequests.delete(ticket);callback(null)}},30000)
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
 s.append(button('Export Termux runtime ZIP','secondary',()=>bridge.exportLocalRuntime()),el('p','','Save the setup ZIP to Downloads, extract it in Termux, and run start-workspace.sh. Keep the bearer token private.'),button('GitHub workspace','secondary',githubWorkspaceSheet));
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
 const names={projects:'Projects',jobs:'Tasks',schedules:'Schedules',files:'Files',job:'Activity',diff:'Changes'};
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
   body.append(button('New / register local project','primary',registerProject));
   if(!data.projects?.length)body.append(el('p','','No local projects yet. Ask Local Chat to build a project.'));
   for(const p of arr(data.projects,100)){
    const c=el('div','workspace-item');c.append(el('strong','',plain(p.title,100)),el('small','',plain(p.id,100)));
    const actions=el('div','workspace-tabs');actions.append(button('Use project','primary',()=>{
     if(active){notify('Wait for the current task.');return}
     let conv=chat();if(!conv)conv=makeChat(p.title);conv.localProject=p.id;persist();closeSheet();closeSide();render();notify('Project selected');input.focus();
    }),button('Files','secondary',()=>workspaceHub('files',p.id)),button('Tasks','secondary',()=>workspaceHub('jobs',p.id)),button('Preview','secondary',()=>bridge.localPreview(p.id)),button('Check','secondary',()=>bridge.localCheck(p.id)),button('Schedule','secondary',()=>scheduleProject(p.id)),button('Development server','secondary',()=>devProject(p.id)),button('Terminal','secondary',()=>terminalSheet(p.id)));
    c.append(actions);body.append(c)
   }
  }else if(tab==='schedules'){
   if(!data.schedules?.length)body.append(el('p','','No active schedules. Select a project to schedule static checks.'));
   for(const item of arr(data.schedules,100)){const card=el('div','workspace-item');card.append(el('strong','',plain(item.project,80)),el('small','',item.enabled?(item.minutes===60?'Hourly':'Daily')+' · next '+new Date(item.next_run*1000).toLocaleString():'Disabled'),button('Change schedule','secondary',()=>scheduleProject(item.project)));body.append(card)}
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
function registerProject(){
 const s=openSheet('Register project'),name=el('input'),title=el('input');name.placeholder='project-id';name.setAttribute('aria-label','Project ID');title.placeholder='Project title';title.setAttribute('aria-label','Project title');
 s.append(el('p','','Register an existing folder inside ~/lc-workspace/projects, or create a new empty folder. No other phone files are exposed.'),name,title,button('Register','primary',()=>{const p=name.value.trim();if(!/^[A-Za-z0-9_-]{1,80}$/.test(p)){notify('Use letters, numbers, underscores or hyphens.');return}bridge.localRegister(p,title.value.trim()||p)}),button('Back to projects','secondary',()=>workspaceHub()));
}
function devProject(project){
 const s=openSheet('Development server'),body=el('div','workspace-view');
 s.append(el('p','','Vite, Next.js, and configured Node/Python development servers run on private loopback ports after native approval. Interactive forms, API requests and WebSockets can reach the approved server. No public deployment.'),button('Start development server','primary',()=>bridge.localDev(project,true)),button('Open live preview','secondary',()=>bridge.localDevPreview(project)),button('Stop server','danger',()=>bridge.localDev(project,false)),button('Refresh status and logs','secondary',()=>devProject(project)),body);
 requestLocal('dev',project,'','',data=>{if(body.isConnected&&data)body.append(el('strong','',data.running?'Server running':'Server stopped'),el('pre','workspace-log',plain(data.log||'No development output yet.',4000)))});
}
function terminalSheet(project){
 const s=openSheet('Project terminal'),field=el('textarea','workspace-editor');field.rows=4;field.value='["python3","-m","unittest","discover","-v"]';field.setAttribute('aria-label','Command argument array');
 s.append(el('p','','Enter a JSON argument array. Only supported development executables are permitted. A command runs only after exact native approval, and is not an OS sandbox.'),field,button('Review command','primary',()=>{
  let argv;try{argv=JSON.parse(field.value);if(!Array.isArray(argv)||!argv.length||argv.some(x=>typeof x!=='string'))throw Error()}catch{notify('Enter a valid JSON array of arguments.');return}
  const ticket=id();localRequests.set(ticket,data=>{if(data?.id)workspaceHub('job',project,data.id);else notify('Command rejected or runtime unavailable.')});try{bridge.manualTerminal(project,ticket,JSON.stringify(argv))}catch{localRequests.delete(ticket);notify('Terminal unavailable.')}
 }));
}
function scheduleProject(project){
 const s=openSheet('Schedule static checks');s.append(el('p','','Run deterministic checks only, while Termux is alive. No model or project scripts are executed.'),button('Every hour','primary',()=>bridge.localSchedule(project,60)),button('Every 24 hours','secondary',()=>bridge.localSchedule(project,1440)),button('Disable schedule','danger',()=>bridge.localSchedule(project,0)),button('View schedules','secondary',()=>workspaceHub('schedules')));
}
function showProjectFile(project,path){
 const s=openSheet('Project file');s.append(el('strong','',path),button('Back to files','secondary',()=>workspaceHub('files',project)));
 const body=el('div','workspace-view');body.append(el('p','','Reading…'));s.append(body);
 requestLocal('read',project,'',path,data=>{
  if(!body.isConnected)return;body.replaceChildren();
  if(!data){body.append(el('p','','File unavailable or protected.'));return}
  body.append(el('small','','Showing up to '+Math.min(data.lines,400)+' of '+data.lines+' lines'),el('pre','workspace-log',data.content),button('Copy shown text','secondary',()=>copy(data.content)));
  if(data.complete){body.append(button('Edit file','secondary',()=>{const editor=el('textarea','workspace-editor');editor.value=data.content;editor.setAttribute('aria-label','File contents');editor.rows=12;body.append(editor,button('Save changes','primary',()=>bridge.localSaveFile(project,path,editor.value,data.sha256)))}))}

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

function memorySheet(){
 const s=openSheet('Saved preferences'),field=el('textarea','workspace-editor');
 field.maxLength=1600;field.rows=7;field.setAttribute('aria-label','Saved preferences');
 try{field.value=bridge.loadState('memory')||''}catch{}
 s.append(el('p','','Optional preferences and facts for future chats. Saved privately on this device. Do not put passwords or tokens here. This does not grant tool access.'),field,button('Save preferences','primary',()=>{try{if(bridge.saveState('memory',field.value)){closeSheet();notify('Preferences saved.')}else notify('Unable to save preferences.')}catch{notify('Unable to save preferences.')}}),button('Clear preferences','danger',()=>{field.value='';try{if(bridge.saveState('memory',''))notify('Preferences cleared.')}catch{}}));
}
function memoryHub(){
 if(!localReady){showLocalConnection();return}
 const s=openSheet('Long-term memory'),body=el('div','workspace-view');
 s.append(el('p','','Local Chat automatically saves relevant user facts and project receipts. It uses local neural embeddings when installed, a local model relevance pass otherwise, and keyword recall if inference is unavailable. No cloud memory service.'),button('Refresh','secondary',memoryHub),button('Manual preferences','secondary',memorySheet),body);
 body.append(el('p','','Loading saved memory…'));
 requestLocal('memory','','','',data=>{
  if(!body.isConnected)return;body.replaceChildren();if(!data){body.append(el('p','','Memory unavailable. Update the Termux runtime.'));return}
  body.append(el('strong','',data.enabled?'Automatic memory is on':'Automatic memory is off'),button(data.enabled?'Turn off automatic memory':'Turn on automatic memory','secondary',()=>bridge.memoryConfigure(!data.enabled)),button('Forget all memories','danger',()=>bridge.memoryForget('all')));
  for(const m of arr(data.items,150)){const card=el('div','workspace-item');card.append(el('p','',plain(m.text,900)),el('small','',plain(m.scope,90)+' · '+(m.model?'Embedded: '+plain(m.model,40):'Lexical index')),button('Forget','secondary',()=>bridge.memoryForget(m.id)));body.append(card)}
  if(!data.items?.length)body.append(el('p','','No saved memories yet.'));
 });
}
function marketplaceHub(){
 if(!localReady){showLocalConnection();return}
 const s=openSheet('Extensions'),body=el('div','workspace-view');
 s.append(el('p','','Browse vetted offline skill and MCP packages. Inspect their content before installing. External MCP servers can still be configured in Termux.'),button('Refresh catalogue','secondary',marketplaceHub),body);
 requestLocal('marketplace','','','',data=>{
  if(!body.isConnected)return;body.replaceChildren();if(!data){body.append(el('p','','Catalogue unavailable. Update the Termux runtime.'));return}
  for(const item of arr(data.items,30)){
   const card=el('div','workspace-item');card.append(el('strong','',plain(item.title,100)),el('small','',item.kind.toUpperCase()+' · '+plain(item.publisher,80)+' · '+plain(item.version,20)),el('p','',plain(item.description,400)));
   const detail=el('details');detail.append(el('summary','','Inspect package'),el('pre','workspace-log',plain(item.content||arr(item.tools,20).join('\n'),3000)));card.append(detail,button(item.installed?'Remove':'Install',item.installed?'secondary':'primary',()=>bridge.marketInstall(item.id,!item.installed)));body.append(card);
  }
 });
}
function workersHub(){
 if(!localReady){showLocalConnection();return}
 const s=openSheet('Compute workers'),body=el('div','workspace-view');
 s.append(el('p','','Use your Windows/Linux laptop or server through an authenticated SSH tunnel. Only approved snapshots or media prompts are transferred.'),button('Connect worker','primary',()=>{
  const d=openSheet('Connect worker'),name=el('input'),port=el('input');name.placeholder='laptop';name.setAttribute('aria-label','Worker name');port.type='number';port.min='18100';port.max='18199';port.value='18100';port.setAttribute('aria-label','SSH tunnel port');
  d.append(el('p','','Run remote_worker.py on your computer. Forward a local Termux port to its loopback worker port using SSH. Your token is requested in a private native dialog.'),name,port,button('Connect','primary',()=>{if(!/^[A-Za-z0-9_-]{1,80}$/.test(name.value)||Number(port.value)<18100||Number(port.value)>18199){notify('Enter a valid name and port 18100–18199.');return}bridge.workerConnect(name.value,Number(port.value))}));
 }),button('Refresh workers','secondary',workersHub),body);
 requestLocal('workers','','','',data=>{
  if(!body.isConnected)return;body.replaceChildren();if(!data){body.append(el('p','','Worker registry unavailable.'));return}
  for(const w of arr(data.workers,8)){
   const card=el('div','workspace-item');card.append(el('strong','',plain(w.name,80)),el('small','',(w.online?'Online':'Offline')+' · tunnel '+w.port+(w.busy?' · busy':'')));
   if(w.online)card.append(el('p','','Build/test: '+(arr(w.recipes,20).join(', ')||'Not enabled')),el('p','','Media workflows: '+(arr(w.profiles,20).map(p=>p.title).join(', ')||'None configured')));
   card.append(button('Remove worker','secondary',()=>bridge.workerRemove(w.name)));body.append(card)
  }
  if(!data.workers?.length)body.append(el('p','','No compute workers registered.'));
 });
}
function mediaStudio(){
 const s=openSheet('Media studio'),body=el('div','workspace-view'),target=el('select'),prompt=el('textarea','workspace-editor'),negative=el('textarea','workspace-editor');
 prompt.rows=4;prompt.maxLength=1000;prompt.placeholder='Describe the image or video you want';prompt.setAttribute('aria-label','Media prompt');
 negative.rows=2;negative.maxLength=1000;negative.placeholder='What should be avoided?';negative.setAttribute('aria-label','Negative prompt');
 const modes=[{name:'Local image · SD-Turbo',kind:'image',worker:'',profile:''},{name:'Local video · Wan preview',kind:'video',worker:'',profile:''}];
 function option(mode){const opt=el('option','',mode.name);opt.value=String(modes.indexOf(mode));target.append(opt)}
 modes.forEach(option);target.setAttribute('aria-label','Rendering workflow');
 const form=el('div','workspace-view'),fields={};
 function number(label,key,value,min,max,step=1){const l=el('label','',label),input=el('input');input.type='number';input.min=String(min);input.max=String(max);input.step=String(step);input.value=String(value);input.setAttribute('aria-label',label);fields[key]=input;l.append(input);form.append(l)}
 function update(){const mode=modes[Number(target.value)]||modes[0];form.replaceChildren();for(const k of Object.keys(fields))delete fields[k];
  number('Seed','seed',Math.floor(Math.random()*2147483647),0,2147483647);
  if(mode.worker){form.append(negative);number('Width','width',mode.kind==='image'?768:512,256,1536,8);number('Height','height',mode.kind==='image'?768:512,256,1536,8);number('Sampling steps','steps',mode.kind==='image'?25:20,1,60);if(mode.kind==='video')number('Video frames','frames',49,1,121);form.append(el('small','','The selected administrator-installed workflow controls supported parameters. Actual output dimensions are verified.'))}
  else if(mode.kind==='image'){number('Sampling steps','steps',4,2,4);form.append(el('small','','512 × 512 local SD-Turbo; seed and steps are adjustable.'))}
  else form.append(el('small','','128 × 128, five-frame experimental local preview. Select a remote workflow for higher-quality video.'));
 }
 target.addEventListener('change',update);update();
 s.append(target,prompt,form,button('Render','primary',()=>{
  const mode=modes[Number(target.value)]||modes[0],text=prompt.value.trim();if(!text){notify('Describe your media first.');return}
  if(active){notify('Wait for the current task.');return}
  if(!mode.worker&&!mediaReady){notify('Connect local media in Settings.');return}
  const settings={prompt:text,negative:mode.worker?negative.value:'',seed:Number(fields.seed.value),width:mode.worker?Number(fields.width.value):512,height:mode.worker?Number(fields.height.value):512,steps:fields.steps?Number(fields.steps.value):4,frames:fields.frames?Number(fields.frames.value):1};
  if(!Number.isInteger(settings.seed)||settings.seed<0||settings.seed>2147483647||!Number.isInteger(settings.steps)){notify('Enter valid rendering settings.');return}
  startStudio(mode,settings);
 }),body);
 if(localReady)requestLocal('workers','','','',data=>{
  if(!body.isConnected)return;
  for(const w of arr(data?.workers,8))if(w.online)for(const p of arr(w.profiles,20)){const mode={name:plain(w.name,70)+' · '+plain(p.title,90),kind:p.kind,worker:w.name,profile:p.id};if(['image','video'].includes(mode.kind)){modes.push(mode);option(mode)}}
 });
 body.append(button('Manage compute workers','secondary',workersHub));
}
function startStudio(mode,settings){
 let c=chat();if(!c)c=makeChat(settings.prompt);
 const source={id:id(),role:'user',content:'Render '+mode.kind+': '+settings.prompt,ui:{}};
 const reply={id:id(),role:'assistant',content:'',ui:{},mode:'off',effort:'instant',work:false};
 c.messages.push(source,reply);active={id:id(),reply,c,element:null,lastSave:now(),pending:false,thinkingAt:null,timer:null,history:[],choice:prefs.model,webStage:null,webPages:[],webLinks:[],mediaKind:mode.kind,mediaStart:performance.now()};
 closeSheet();closeSide();inner.replaceChildren();for(let i=0;i<c.messages.length;i++){const item=row(c.messages[i],i);if(c.messages[i]===reply)active.element=item}
 const job=active;job.timer=setInterval(()=>updateThinkingDisplay(job),100);updateHeader();renderHistory();resize();pin(true);persist();
 try{bridge.studioRender(job.id,mode.kind,mode.worker,mode.profile,JSON.stringify(settings))}catch{finish('Could not start media studio.',true)}
}
