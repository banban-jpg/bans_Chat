import {createApi,ApiError,errorMessage,renderMarkdown,renderPublished} from './api.js?v=20261110';
import {ChatConnection} from './stomp.js';
const $=id=>document.getElementById(id),values=form=>Object.fromEntries(new FormData(form));
const state={me:null,screen:'directory',employeePage:0,documentPage:0,room:0,rooms:[],people:new Map(),messages:new Map(),cursor:0,pending:null,aiPending:false,epoch:0};
const api=createApi(expired),connection=new ChatConnection(api,{state:text=>{$('connection').textContent=text;},ready:()=>run(async()=>{await refreshRooms();await recover();}),message:incoming});
function notice(text,error=false){$('status').textContent=text;$('status').dataset.error=String(error);}
function fail(error){notice(errorMessage(error.status),true);}
async function run(action){try{await action();}catch(error){fail(error);}}
function form(id,action){$(id).addEventListener('submit',async event=>{event.preventDefault();const button=event.currentTarget.querySelector('button');button.disabled=true;try{await action(values(event.currentTarget),event.currentTarget);}catch(error){fail(error);}finally{button.disabled=false;}});}
function button(text,action){const node=document.createElement('button');node.type='button';node.textContent=text;node.addEventListener('click',()=>run(action));return node;}
function item(parent,text){const node=document.createElement('li');node.textContent=text;parent.appendChild(node);return node;}
function expired(){
  connection.stop();state.epoch++;state.me=null;state.room=0;state.rooms=[];state.people.clear();state.messages.clear();state.pending=null;clearTimeout(state.pendingTimer);
  api.reset();$('workspace').hidden=true;$('auth').hidden=!!$('first-admin-setup');$('logout').hidden=true;$('identity').textContent='';
  for(const id of ['employee-results','owner-results','rooms','messages','document-results','document-view','ai-messages','activation-code'])$(id).replaceChildren();
  clearDocumentPreview();
  $('document-search-summary').textContent='검색어를 입력해 문서를 찾아보세요.';$('document-page').textContent='';$('document-action-result').textContent='';state.documentPage=0;
  $('document-prev').disabled=true;$('document-more').disabled=true;selectDocumentTab('search');
  state.aiPending=false;$('ai-welcome').hidden=false;$('ai-question').disabled=false;$('ai-send').disabled=false;
  for(const node of document.querySelectorAll('textarea,input:not([type=checkbox])'))node.value='';
  document.querySelectorAll('input[type=checkbox]').forEach(node=>node.checked=false);
  $('message-form').elements.content.readOnly=false;
  $('message-form').elements.content.disabled=true;$('message-send').disabled=true;
  $('room-title').textContent='대화를 선택해 주세요';$('room-subtitle').textContent='왼쪽에서 대화를 고르거나 새 대화를 시작하세요.';$('room-avatar').textContent='?';$('room-filter').value='';
  $('chat-empty').textContent='대화를 선택하면 메시지가 여기에 표시됩니다.';$('chat-empty').hidden=false;
  notice('세션이 만료되었습니다. 다시 로그인하세요.',true);
}
async function signedIn(){
  state.me=await api.request('/api/auth/me');state.epoch++;$('auth').hidden=true;$('workspace').hidden=false;$('logout').hidden=false;
  $('identity').textContent=state.me.employeeCode+' · '+state.me.departmentCode;
  document.querySelectorAll('[data-role]').forEach(node=>node.hidden=!state.me.roles.includes(node.dataset.role));
  const departments=await api.request('/api/departments');
  document.querySelectorAll('select.departments').forEach(select=>{select.replaceChildren();if(!select.required){const all=document.createElement('option');all.value='';all.textContent='전체';select.appendChild(all);}for(const d of departments){const option=document.createElement('option');option.value=d.departmentCode;option.textContent=d.departmentName;select.appendChild(option);}});
  const examples=await api.request('/api/ai/questions/examples');$('ai-examples').replaceChildren();for(const text of examples.questions){const chip=button(text,()=>{$('ai-question').value=text;$('ai-question').focus();});chip.className='ai-example';$('ai-examples').appendChild(chip);}
  $('ai-session-note').textContent=examples.geminiEnabled?'Gemini 모드':'Mock 시연';$('ai-notice').textContent=examples.notice;
  show('directory');await searchEmployees();
  try{const page=await api.request('/api/employees?name=&departmentId=&task=&page=0&size=100&sort=employeeId');state.people=new Map(page.items.map(person=>[person.employeeId,person.displayName]));}catch{state.people.clear();}
  connection.start();notice('로그인되었습니다. 가상 데이터만 사용하세요.');
}
function show(screen){
  if(!state.me)return;if(screen==='admin'&&!state.me.roles.includes('ACCOUNT_ADMIN')){fail(new ApiError(403));return;}
  state.screen=screen;document.querySelectorAll('.screen').forEach(node=>node.hidden=node.id!==screen);
  document.querySelectorAll('[data-screen]').forEach(node=>{if(node.dataset.screen===screen)node.setAttribute('aria-current','page');else node.removeAttribute('aria-current');});
  $('activation-code').textContent='';
  if(screen==='chat')run(async()=>{await refreshRooms();await recover();});
  $(screen).querySelector('h1').setAttribute('tabindex','-1');$(screen).querySelector('h1').focus();
}
document.querySelectorAll('[data-screen]').forEach(node=>node.onclick=()=>show(node.dataset.screen));
form('login-form',async(data,form)=>{try{await api.request('/api/auth/login',{method:'POST',body:data});}catch(error){if(error.status===401){notice('직원 코드 또는 비밀번호가 올바르지 않습니다.',true);return;}throw error;}form.reset();api.reset();await signedIn();});
form('activate-form',async(data,form)=>{await api.request('/api/auth/activate',{method:'POST',body:data});form.reset();notice('활성화되었습니다. 새 비밀번호로 로그인하세요.');});
$('logout').onclick=()=>run(async()=>{await api.request('/api/auth/logout',{method:'POST'});expired();notice('로그아웃되었습니다.');});
function renderPeople(parent,people){parent.replaceChildren();for(const employee of people){const li=item(parent,employee.displayName+' · '+employee.departmentCode+' · '+employee.jobTitle+' · '+employee.companyEmail+' · 내선 '+employee.extensionNo);if(employee.employeeId!==state.me.employeeCode)li.appendChild(button('대화하기',()=>openRoom(employee.employeeId)));}if(!people.length)item(parent,'검색 결과가 없습니다.');}
async function searchEmployees(){const query=new URLSearchParams({...values($('employee-search')),page:state.employeePage,size:10});const page=await api.request('/api/employees?'+query);renderPeople($('employee-results'),page.items);$('employee-page').textContent='총 '+page.total+'명 · '+(page.page+1)+'페이지';$('employee-prev').disabled=page.page===0;$('employee-next').disabled=(page.page+1)*page.size>=page.total;}
form('employee-search',async()=>{state.employeePage=0;await searchEmployees();notice('직원 검색이 완료되었습니다.');});
$('employee-prev').onclick=()=>run(async()=>{state.employeePage=Math.max(0,state.employeePage-1);await searchEmployees();});
$('employee-next').onclick=()=>run(async()=>{state.employeePage++;await searchEmployees();});
form('owner-search',async data=>{const page=await api.request('/api/tasks/owners?'+new URLSearchParams(data));renderPeople($('owner-results'),page.items);notice('담당자 조회가 완료되었습니다.');});
async function refreshRooms(){
  const epoch=state.epoch,rooms=await api.request('/api/chat/rooms');if(epoch!==state.epoch)return;state.rooms=rooms;renderRoomList();
}
function renderRoomList(){
  const rooms=state.rooms;
  const filter=$('room-filter').value.trim().toUpperCase(),list=$('rooms');list.replaceChildren();
  for(const room of rooms.filter(entry=>entry.otherEmployeeId.toUpperCase().includes(filter)||(state.people.get(entry.otherEmployeeId)||'').toUpperCase().includes(filter))){
    const li=document.createElement('li'),entry=document.createElement('button');entry.type='button';entry.className='room-button';
    entry.setAttribute('aria-current',String(Number(room.roomId)===state.room));entry.onclick=()=>run(()=>selectRoom(Number(room.roomId),room.otherEmployeeId));
    const avatar=document.createElement('span');avatar.className='room-avatar';avatar.setAttribute('aria-hidden','true');avatar.textContent=room.otherEmployeeId.slice(-2);
    const label=document.createElement('span');label.className='room-label';
    const name=document.createElement('span');name.className='room-name';name.textContent=state.people.get(room.otherEmployeeId)||room.otherEmployeeId;
    const preview=document.createElement('span');preview.className='room-preview';preview.textContent=room.otherEmployeeId+(room.lastRoomSeq?' · 메시지 '+room.lastRoomSeq+'개':' · 새 대화');
    label.append(name,preview);entry.append(avatar,label);
    if(room.unreadCount){const badge=document.createElement('span');badge.className='unread-badge';badge.textContent=room.unreadCount>99?'99+':String(room.unreadCount);badge.setAttribute('aria-label','읽지 않은 메시지 '+room.unreadCount+'개');entry.append(badge);}
    li.append(entry);list.append(li);
  }
  if(!list.children.length){const empty=item(list,filter?'일치하는 대화가 없습니다.':'아직 대화가 없습니다.');empty.className='empty-room';}
}
async function openRoom(employee){if(state.pending)throw new ApiError(409);const room=await api.request('/api/chat/rooms',{method:'POST',body:{recipientEmployeeId:employee}});await selectRoom(Number(room.conversationId),employee);show('chat');}
async function selectRoom(id,employee){
  if(state.pending)throw new ApiError(409);
  if(state.room!==id)$('message-form').reset();
  state.room=id;state.messages.clear();state.cursor=0;$('messages').replaceChildren();$('messages').parentElement.scrollTop=0;
  $('room-title').textContent=state.people.get(employee)||employee;$('room-subtitle').textContent=employee+' · 1:1 대화 · 가상 데이터만 공유하세요';$('room-avatar').textContent=employee.slice(-2);
  $('chat-empty').textContent='메시지를 불러오는 중입니다.';$('chat-empty').hidden=false;
  $('message-form').elements.content.disabled=false;$('message-send').disabled=false;
  await refreshRooms();await recover();
}
function merge(items){for(const message of items)state.messages.set(message.roomSeq,message);if(state.messages.size>500){const keys=[...state.messages.keys()].sort((a,b)=>a-b);for(const key of keys.slice(0,keys.length-500))state.messages.delete(key);notice('화면은 최근 500건까지 보관합니다.');}}
function renderMessages(){
  const list=$('messages'),history=list.parentElement,nearBottom=history.scrollHeight-history.scrollTop-history.clientHeight<90;
  list.replaceChildren();for(const message of [...state.messages.values()].sort((a,b)=>a.roomSeq-b.roomSeq)){
    const row=document.createElement('li');if(message.senderEmployeeId===state.me.employeeCode)row.className='mine';
    const meta=document.createElement('span');meta.className='message-meta';meta.textContent=(row.className==='mine'?'나':message.senderEmployeeId)+' · #'+message.roomSeq;
    const bubble=document.createElement('span');bubble.className='message-bubble';bubble.textContent=message.content;
    row.append(meta,bubble);list.append(row);
  }
  $('chat-empty').textContent=state.room?'아직 메시지가 없습니다. 첫 메시지를 보내보세요.':'대화를 선택하면 메시지가 여기에 표시됩니다.';
  $('chat-empty').hidden=!!list.children.length;$('older').disabled=!state.cursor||state.messages.size>=500;
  if(nearBottom)history.scrollTop=history.scrollHeight;
}
async function markRead(){if(!state.room||state.screen!=='chat'||document.hidden||!state.messages.size)return;const seq=Math.max(...state.messages.keys()),roomId=state.room;if(!connection.send('/app/chat.read',{roomId,lastReadSeq:seq}))await api.request('/api/chat/rooms/'+roomId+'/read-state',{method:'PUT',body:{lastReadSeq:seq}});}
let recovery;
async function recover(){
  if(!state.room)return;if(recovery){await recovery;if(!state.room)return;}
  const room=state.room,epoch=state.epoch,known=state.messages.size?Math.max(...state.messages.keys()):0;
  recovery=(async()=>{let before=0,page;
    for(let count=0;count<10;count++){
      page=await api.request('/api/chat/rooms/'+room+'/messages?size=50&beforeSeq='+before);if(room!==state.room||epoch!==state.epoch)return;
      merge(page.items);state.cursor=page.nextBeforeSeq;
      if(!known||!page.items.length||page.items.some(m=>m.roomSeq<=known)||!page.nextBeforeSeq)break;
      before=page.nextBeforeSeq;if(count===9)notice('최근 500건을 복구했습니다. 더 이전 기록은 현재 화면의 표시 범위 밖입니다.',true);
    }
    renderMessages();await markRead();
  })();try{await recovery;}finally{recovery=null;}
}
async function older(){if(!state.room||!state.cursor)return;const room=state.room,epoch=state.epoch,history=$('messages').parentElement,priorHeight=history.scrollHeight,priorTop=history.scrollTop;const page=await api.request('/api/chat/rooms/'+room+'/messages?size=50&beforeSeq='+state.cursor);if(room!==state.room||epoch!==state.epoch)return;merge(page.items);state.cursor=page.nextBeforeSeq;renderMessages();history.scrollTop=priorTop+history.scrollHeight-priorHeight;}
function settle(message){const pending=state.pending;if(!pending)return;clearTimeout(state.pendingTimer);if(state.room===pending.roomId){merge([message]);renderMessages();}state.pending=null;$('message-form').reset();$('message-form').elements.content.readOnly=false;notice('메시지가 전송되었습니다.');run(async()=>{await markRead();await refreshRooms();});}
function incoming(subscription,data){
  if(!state.me)return;
  if(subscription==='s0'){if(data.roomId===state.room){merge([data]);renderMessages();run(markRead);}run(refreshRooms);}
  else if(subscription==='s1'){if(state.pending&&data.clientRequestId===state.pending.clientRequestId&&data.roomId===state.pending.roomId)settle({roomSeq:data.roomSeq,senderEmployeeId:state.me.employeeCode,content:state.pending.content});run(refreshRooms);}
  else if(subscription==='s2'){notice('채팅 요청이 거부되었습니다. 권한·입력·연결을 확인하세요.',true);}
}
async function confirmPending(pending){if(state.pending!==pending)return;try{const result=await api.request('/api/chat/rooms/'+pending.roomId+'/messages',{method:'POST',body:{clientRequestId:pending.clientRequestId,content:pending.content}});if(state.pending===pending)settle(result);}catch(error){if(state.pending===pending){notice(errorMessage(error.status)+' 동일한 요청으로 전송을 다시 확인할 수 있습니다.',true);}}}
form('message-form',async data=>{
  if(!state.room)throw new ApiError(400);
  if(state.pending){await confirmPending(state.pending);return;}
  if(!data.content.trim()||[...data.content].length>2000||data.content.includes('\0'))throw new ApiError(400);
  const pending={roomId:state.room,clientRequestId:crypto.randomUUID(),content:data.content};state.pending=pending;$('message-form').elements.content.readOnly=true;
  if(connection.send('/app/chat.send',pending)){notice('전송 확인 중');state.pendingTimer=setTimeout(()=>confirmPending(pending),4000);}else await confirmPending(pending);
});
$('rooms-refresh').onclick=()=>run(refreshRooms);$('older').onclick=()=>run(older);$('reconnect').onclick=()=>{connection.start();run(recover);};
$('room-filter').addEventListener('input',renderRoomList);
$('new-chat').onclick=()=>{show('directory');$('employee-search').querySelector('[name="name"]').focus();notice('직원을 검색한 뒤 대화하기를 누르세요.');};
$('message-content').addEventListener('keydown',event=>{if(event.key==='Enter'&&!event.shiftKey&&!event.isComposing){event.preventDefault();if(!$('message-content').disabled)$('message-form').requestSubmit();}});
document.addEventListener('visibilitychange',()=>{if(!document.hidden&&state.me&&state.screen==='chat')run(recover);});
function selectDocumentTab(name,focus=false){
  const tab=$('document-tab-'+name);if(!tab||tab.hidden)return;
  for(const choice of ['search','create','manage']){const target=$('document-tab-'+choice),panel=$({search:'document-discover',create:'document-new',manage:'document-manage'}[choice]);const selected=choice===name;target.setAttribute('aria-selected',String(selected));target.tabIndex=selected?0:-1;panel.hidden=!selected;}
  if(focus)tab.focus();
}
function clearDocumentPreview(){const empty=document.createElement('p');empty.className='document-empty';empty.textContent='검색 결과에서 문서를 선택하면 여기에 내용이 표시됩니다.';$('document-view').replaceChildren(empty);}
document.querySelectorAll('[data-document-tab]').forEach(tab=>{
  tab.addEventListener('click',()=>selectDocumentTab(tab.dataset.documentTab));
  tab.addEventListener('keydown',event=>{if(!['ArrowLeft','ArrowRight','Home','End'].includes(event.key))return;const tabs=[...document.querySelectorAll('[data-document-tab]:not([hidden])')];const index=tabs.indexOf(tab);const next=event.key==='Home'?0:event.key==='End'?tabs.length-1:(index+(event.key==='ArrowRight'?1:-1)+tabs.length)%tabs.length;event.preventDefault();selectDocumentTab(tabs[next].dataset.documentTab,true);});
});
const documentActions={
  published:['게시된 문서의 현재 내용을 확인합니다.','게시본 보기',[]],
  draft:['검토 요청 전인 초안의 본문을 수정합니다.','초안 저장',['version']],
  versions:['게시 문서에 새 초안 버전을 만듭니다. 새 버전도 검토가 필요합니다.','새 버전 작성',['version']],
  'review-request':['검토자에게 문서 읽기와 승인 권한을 먼저 부여해야 합니다.','검토 요청',['person']],
  approve:['지정된 검토자만 승인할 수 있습니다. 승인하면 문서가 게시됩니다.','승인·게시',[]],
  reject:['지정된 검토자가 검토 요청을 반려합니다.','반려',[]],
  grant:['문서 소유자가 직원에게 READ 또는 APPROVE 권한을 부여합니다.','권한 부여',['person','permission']],
  revoke:['문서 소유자가 직원의 권한을 철회합니다.','권한 철회',['person','permission']],
  withdraw:['게시 문서를 폐기합니다. 폐기 후에는 검색·열람할 수 없습니다.','문서 폐기',[]]
};
function updateDocumentAction(){
  const action=$('document-action').value,[help,submit,fields]=documentActions[action]||documentActions.published;
  $('document-action-help').textContent=help;$('document-action-submit').textContent=submit;$('document-action-result').textContent='';
  $('document-person-label').textContent=action==='review-request'?'검토자 직원 코드':'대상 직원 코드';
  for(const group of document.querySelectorAll('[data-document-fields]')){const visible=fields.includes(group.dataset.documentFields);group.hidden=!visible;for(const control of group.querySelectorAll('input,select,textarea')){control.disabled=!visible;control.required=visible&&(control.name==='employeeId'||control.name==='body');}}
}
$('document-action').addEventListener('change',updateDocumentAction);$('document-action').addEventListener('input',updateDocumentAction);updateDocumentAction();
async function searchDocuments(){
  const page=await api.request('/api/documents/search?'+new URLSearchParams({...values($('document-search')),page:state.documentPage,size:10}));
  clearDocumentPreview();
  const results=$('document-results');results.replaceChildren();
  for(const hit of page.items){
    const li=document.createElement('li');li.className='document-result';
    const title=document.createElement('h3');title.textContent=hit.title;
    const excerpt=document.createElement('p');excerpt.textContent=hit.excerpt;
    const open=button('내용 보기',()=>openSource('/api/documents/'+hit.documentId+'/versions/'+hit.versionId+'/fragments/'+hit.fragmentId));open.className='document-result-open';
    li.append(title,excerpt,open);results.appendChild(li);
  }
  $('document-search-summary').textContent=page.items.length?'검색 결과 · '+(state.documentPage+1)+'페이지':'접근 가능한 검색 결과가 없습니다.';
  $('document-page').textContent=page.items.length?String(state.documentPage+1)+'페이지':'';
  $('document-prev').disabled=state.documentPage===0;$('document-more').disabled=!page.hasMore;
}
async function openSource(path){
  if(!/^\/api\/documents\/[1-9][0-9]*\/versions\/[1-9][0-9]*\/fragments\/[1-9][0-9]*$/.test(path))throw new ApiError(400);
  const source=await api.request(path);show('documents');selectDocumentTab('search');$('document-view').replaceChildren();renderMarkdown($('document-view'),source.content);
  $('document-view').scrollIntoView({block:'nearest',behavior:'smooth'});notice('현재 권한으로 문서 근거를 확인했습니다.');
}
form('document-search',async()=>{state.documentPage=0;await searchDocuments();});
$('document-prev').onclick=()=>run(async()=>{state.documentPage=Math.max(0,state.documentPage-1);await searchDocuments();});
$('document-more').onclick=()=>run(async()=>{state.documentPage++;await searchDocuments();});
form('document-create',async(data,form)=>{
  const body={...data,aiSearchable:true,externalAiAllowed:false};if(data.scope==='DEPARTMENT')body.departmentId=state.me.departmentCode;
  const code=await api.request('/api/documents',{method:'POST',body});$('document-workflow').elements.code.value=code;form.reset();
  selectDocumentTab('manage');$('document-action').value='grant';updateDocumentAction();$('document-action-result').textContent='초안 '+code+'이 작성되었습니다. 검토자에게 읽기와 승인 권한을 부여한 뒤 검토를 요청하세요.';
  notice('초안이 작성되었습니다: '+code);
});
form('document-workflow',async data=>{
  const path='/api/documents/'+encodeURIComponent(data.code);let method='POST',suffix=data.action,body;
  if(data.action==='published'){
    const published=await api.request(path+'/published');$('document-view').replaceChildren();renderPublished($('document-view'),published.renderedHtml);
    const heading=document.createElement('h2');heading.textContent=published.title+' · 버전 '+published.versionNo;$('document-view').prepend(heading);
    selectDocumentTab('search');$('document-view').scrollIntoView({block:'nearest',behavior:'smooth'});notice('현재 게시본을 확인했습니다.');return;
  }
  if(data.action==='grant'||data.action==='revoke'){suffix='grants';method=data.action==='revoke'?'DELETE':'POST';body={employeeId:data.employeeId,permission:data.permission};}
  else if(data.action==='review-request')body={reviewerEmployeeId:data.employeeId};
  else if(data.action==='draft'||data.action==='versions'){suffix=data.action==='draft'?'versions/draft':'versions';method=data.action==='draft'?'PUT':'POST';body={format:data.format,body:data.body,aiSearchable:true,externalAiAllowed:false};}
  if(!['approve','reject','withdraw','grant','revoke','review-request','draft','versions'].includes(data.action))throw new ApiError(400);
  await api.request(path+'/'+suffix,{method,body});
  $('document-action-result').textContent=data.code+' · '+documentActions[data.action][1]+' 완료';notice('문서 작업이 완료되었습니다. '+documentActions[data.action][1]);
});
function scrollAi(){const history=$('ai-chat-body');history.scrollTop=history.scrollHeight;}
function aiMessage(sender,text){
  $('ai-welcome').hidden=true;
  const row=document.createElement('li');row.className='ai-message-row ai-message-'+sender;
  if(sender==='assistant'){const avatar=document.createElement('span');avatar.className='ai-message-avatar';avatar.setAttribute('aria-hidden','true');avatar.textContent='✦';row.appendChild(avatar);}
  const stack=document.createElement('div');stack.className='ai-message-stack';
  const label=document.createElement('span');label.className='ai-message-label';label.textContent=sender==='user'?'나':'BANS 도우미';
  const bubble=document.createElement('div');bubble.className='ai-message-bubble';bubble.textContent=text;
  stack.append(label,bubble);row.appendChild(stack);$('ai-messages').appendChild(row);
  while($('ai-messages').children.length>40)$('ai-messages').firstElementChild.remove();
  scrollAi();return {row,stack,bubble};
}
function aiResult(message,answer){
  const {row,stack,bubble}=message;row.classList.remove('ai-message-pending');bubble.replaceChildren();
  const content=document.createElement('p');content.textContent=answer.answer;bubble.appendChild(content);
  for(const source of answer.sources){const sourceRow=document.createElement('div');sourceRow.className='ai-source';const title=document.createElement('span');title.textContent=source.title;sourceRow.append(title,button('문서 근거 보기',()=>openSource(source.url)));bubble.appendChild(sourceRow);}
  const kind=document.createElement('span');kind.className='ai-message-kind';kind.textContent=answer.answerType==='STRUCTURED'?'직원 DB 조회':answer.answerType==='DOCUMENT'?'문서 근거 확인':'답변 가능한 근거 없음';stack.appendChild(kind);scrollAi();
}
$('ai-form').addEventListener('submit',async event=>{
  event.preventDefault();if(state.aiPending)return;
  const form=event.currentTarget;if(!form.reportValidity())return;
  const question=form.elements.question.value.trim();if(!question||[...question].length>200){notice('질문을 200자 이내로 입력해 주세요.',true);return;}
  const epoch=state.epoch;state.aiPending=true;$('ai-send').disabled=true;form.elements.question.disabled=true;form.elements.question.value='';
  aiMessage('user',question);const pending=aiMessage('assistant','답변을 찾고 있어요…');pending.row.classList.add('ai-message-pending');
  try{
    const answer=await api.request('/api/ai/questions',{method:'POST',body:{question}});
    if(epoch!==state.epoch)return;aiResult(pending,answer);notice('답변을 확인했습니다.');
  }catch(error){
    if(epoch!==state.epoch)return;pending.row.classList.remove('ai-message-pending');pending.row.classList.add('ai-message-error');
    pending.bubble.textContent=errorMessage(error.status);form.elements.question.value=question;fail(error);scrollAi();
  }finally{
    if(epoch===state.epoch){state.aiPending=false;$('ai-send').disabled=false;form.elements.question.disabled=false;if(state.screen==='ai')form.elements.question.focus();}
  }
});
$('ai-question').addEventListener('keydown',event=>{if(event.key==='Enter'&&!event.shiftKey&&!event.isComposing){event.preventDefault();if(!state.aiPending)$('ai-form').requestSubmit();}});
form('admin-create',async(data,form)=>{await api.request('/api/admin/employees',{method:'POST',body:data});form.reset();notice('가상 직원이 등록되었습니다. 계정·역할은 자동 생성되지 않습니다.');});
form('admin-change',async data=>{if(!['status','department'].includes(data.action))throw new ApiError(400);const body=data.action==='status'?{status:data.status}:{departmentId:data.departmentId};await api.request('/api/admin/employees/'+encodeURIComponent(data.employeeId)+'/'+data.action,{method:'PATCH',body});notice('직원 정보가 변경되었습니다.');});
form('activation-issue',async data=>{$('activation-code').textContent='';const code=await api.request('/api/admin/activations',{method:'POST',body:data});$('activation-code').textContent=code.code;notice('활성화 코드가 발급되었습니다. 안전하게 전달한 뒤 표시를 지우세요.');});
$('clear-code').onclick=()=>{$('activation-code').textContent='';};
if($('setup-refresh'))$('setup-refresh').onclick=()=>location.reload();
window.addEventListener('pagehide',()=>{connection.stop();$('activation-code').textContent='';$('ai-messages').replaceChildren();$('ai-question').value='';});
run(async()=>{try{await signedIn();}catch(error){if(error.status===401)notice($('first-admin-setup')?'로컬 Oracle 설정 파일에 EMP-001 비밀번호를 지정하고 서버를 다시 시작하세요.':'가상 직원 계정으로 로그인하세요.');else throw error;}});
