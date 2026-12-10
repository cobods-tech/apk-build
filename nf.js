(function(){var c=window.__nfc;if(!c||window.__nfRun)return;window.__nfRun=1;var t0=Date.now(),d={},TMAX=150000,iv;
var box=document.createElement('div');box.style.cssText='position:fixed;left:0;right:0;bottom:0;z-index:2147483647;background:rgba(0,0,0,.82);color:#9f9;font:12px/1.5 -apple-system,sans-serif;padding:7px 10px;pointer-events:none;white-space:pre-wrap';document.documentElement.appendChild(box);
function set(s,err){var left=Math.max(0,Math.round((TMAX-(Date.now()-t0))/1000));box.style.color=err?'#f88':'#9f9';box.textContent='Netflix 自动登录 · 第'+Math.round((Date.now()-t0)/1000)+'秒（超时前还剩'+left+'秒）\n当前：'+s}
function stop(msg){clearInterval(iv);set(msg,true);setTimeout(function(){box.remove()},6000)}
function vis(e){if(!e)return false;var r=e.getBoundingClientRect();return r.width>0&&r.height>0}
function setv(el,v){try{Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,'value').set.call(el,v)}catch(e){el.value=v}el.dispatchEvent(new Event('input',{bubbles:true}));el.dispatchEvent(new Event('change',{bubbles:true}))}
function txt(e){return (e.innerText||e.textContent||'').trim()}
function find(re,sel){var l=document.querySelectorAll(sel||'button,a,[role=button]');for(var i=0;i<l.length;i++){if(re.test(txt(l[i]))&&vis(l[i]))return l[i]}return null}
function inputs(){var l=document.querySelectorAll('input'),o=[];for(var i=0;i<l.length;i++){var t=l[i].type;if(vis(l[i])&&t!=='hidden'&&t!=='checkbox'&&t!=='submit')o.push(l[i])}return o}
function fill(el,v,cb){el.focus();try{el.select()}catch(e){}try{document.execCommand('insertText',false,v)}catch(e){}setTimeout(function(){if(el.value===v){cb(true);return}setv(el,v);setTimeout(function(){if(el.value===v){cb(true);return}el.focus();try{el.select()}catch(e){}if(window.NB)NB.type(v);setTimeout(function(){cb(el.value===v)},1500)},300)},300)}
function step(){if(find(/^(登出|登出帳戶|Sign Out)$/)){if(window.NB)NB.done();stop('登录成功');return}
var ins=inputs(),pw=null,em=null,i;for(i=0;i<ins.length;i++){if(ins[i].type==='password')pw=ins[i]}
var lb=find(/^(登录|登入|登錄|Sign In)$/,'button'),cb=find(/^(继续|繼續|Continue|Next)$/,'button');
if(!(d.e&&!d.e2))for(i=0;i<ins.length;i++){if(ins[i].type!=='password'&&!ins[i].readOnly){em=ins[i];break}}
var up=find(/改为使用密码|使用密码|Use password|Use a password/),h=find(/^(获取帮助|Need help\??|Get help)$/);
if(pw&&lb){set('密码页，正在填写密码');if(!d.p){d.p=1;fill(pw,c.p,function(ok){if(!ok){set('密码填写失败，请手动输入',true);pw.blur();return}setTimeout(function(){var b=find(/^(登录|登入|登錄|Sign In)$/,'button');if(b)b.click();else set('没找到登录按钮，请手动点击',true)},1500)})}}
else if(up){set('正在切换到密码登录');if(!d.u){d.u=1;setTimeout(function(){if(up.isConnected)up.click()},1500)}}
else if(h&&/代码|verification code|enter code/i.test(document.body.innerText)){set('验证码页，正在点获取帮助');if(!d.h||(!d.h2&&Date.now()-d.ht>4000)){d.h2=!!d.h;d.h=1;d.ht=Date.now();setTimeout(function(){if(h.isConnected)h.click()},1500)}}
else if(em&&cb){set('邮箱页，正在填写邮箱');if(!d.e){d.e=1;fill(em,c.a,function(ok){if(!ok){d.e2=1;set('邮箱填写失败，请手动输入',true);em.blur();return}setTimeout(function(){var b=find(/^(继续|繼續|Continue|Next)$/,'button');if(b)b.click();else set('没找到继续按钮，请手动点击',true)},1500)})}}
else set('等待页面加载…')}
set('启动中…');
iv=setInterval(function(){try{if(Date.now()-t0>TMAX){window.__nfRun=0;stop('超时，未能自动完成，请手动操作');return}step()}catch(e){set('脚本出错：'+e.message,true)}},700);
})();
