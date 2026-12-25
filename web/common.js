const $=s=>document.querySelector(s), $$=s=>[...document.querySelectorAll(s)];
const esc=s=>String(s??'').replace(/[&<>"']/g,c=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
const money=v=>'R$ '+Number(v||0).toFixed(2).replace('.',',');
const wa=(phone,msg)=>'https://wa.me/'+String(phone||'').replace(/\D/g,'').replace(/^(\d{10,11})$/,'55$1')+'?text='+encodeURIComponent(msg);
function toast(m){const t=$('#toast');if(!t)return alert(m);t.textContent=m;t.style.display='block';setTimeout(()=>t.style.display='none',4200)}
async function api(path,opt={}){const tok=localStorage.getItem('banhoai_token');const r=await fetch(path,{...opt,headers:{'Content-Type':'application/json',...(tok?{Authorization:'Bearer '+tok}:{}),...(opt.headers||{})}});const d=await r.json().catch(()=>({}));if(!r.ok)throw new Error(d.error||d.message||('Erro '+r.status));return d}
window.addEventListener('error',e=>{try{fetch('/api/logs/client',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({source:'cliente',where:location.pathname,message:String(e.message||'Erro sem mensagem')})})}catch(_){}});
