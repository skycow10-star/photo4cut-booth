var V='booth-v10';
var FILES=['./','./index.html','./manifest.json','./icon-192.png','./icon-512.png','./lib/gifenc.js','./lib/qrcode.js'];
var IMGS=['bg.jpg','pat_pink.jpg','pat_sky.jpg','pat_lav.jpg','btn_go.png','btn_gif.png','btn_qr.png','btn_wait.png','btn_nocam.png','btn_print.png','btn_save.png','btn_redo.png','btn_done.png','btn_pickok.png','btn_pickclear.png','btn_repick.png','t_pick.png','t_done.png','t_hint.png','t_logo.png','num_1.png','num_2.png','num_3.png','num_4.png','num_5.png','num_6.png','num_7.png','num_8.png','num_9.png'].map(function(f){return './img/'+f});
self.addEventListener('install',function(e){e.waitUntil(caches.open(V).then(function(c){return c.addAll(FILES).then(function(){return Promise.all(IMGS.map(function(u){return c.add(u).catch(function(){})}))})}).then(function(){return self.skipWaiting()}));});
self.addEventListener('activate',function(e){e.waitUntil(caches.keys().then(function(ks){return Promise.all(ks.filter(function(k){return k!==V}).map(function(k){return caches.delete(k)}))}).then(function(){return self.clients.claim()}));});
self.addEventListener('fetch',function(e){
  if(e.request.method!=='GET')return;
  e.respondWith(caches.match(e.request,{ignoreSearch:true}).then(function(hit){
    var net=fetch(e.request).then(function(r){if(r&&r.ok){var cp=r.clone();caches.open(V).then(function(c){c.put(e.request,cp)});}return r;}).catch(function(){return hit;});
    return hit||net;
  }));
});
