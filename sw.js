var V='booth-v22';
var FILES=['./','./index.html','./manifest.json','./icon-192.png','./icon-512.png','./lib/gifenc.js','./lib/qrcode.js','./fonts/PretendardVariable.woff2'];
var IMGS=['frame_spring.jpg','frame_grid.jpg','frame_film.jpg','frame_check.jpg','frame_doodle.jpg','frame_animal.jpg','frame_strawberry.jpg','frame_clover.jpg','frame_dream.jpg','frame_squirrel.jpg','frame_xmaswhite.jpg','frame_xmasnight.jpg','frame_aurora.jpg','logo_byeolmorae.png'].map(function(f){return './img/'+f});
self.addEventListener('install',function(e){e.waitUntil(caches.open(V).then(function(c){return c.addAll(FILES).then(function(){return Promise.all(IMGS.map(function(u){return c.add(u).catch(function(){})}))})}).then(function(){return self.skipWaiting()}));});
self.addEventListener('activate',function(e){e.waitUntil(caches.keys().then(function(ks){return Promise.all(ks.filter(function(k){return k!==V}).map(function(k){return caches.delete(k)}))}).then(function(){return self.clients.claim()}));});
self.addEventListener('fetch',function(e){
  if(e.request.method!=='GET')return;
  e.respondWith(caches.match(e.request,{ignoreSearch:true}).then(function(hit){
    var net=fetch(e.request).then(function(r){if(r&&r.ok){var cp=r.clone();caches.open(V).then(function(c){c.put(e.request,cp)});}return r;}).catch(function(){return hit;});
    return hit||net;
  }));
});
