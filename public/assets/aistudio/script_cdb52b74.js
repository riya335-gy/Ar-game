'use strict';
const $=s=>document.querySelector(s), rnd=(a,b)=>a+Math.random()*(b-a), ri=(a,b)=>Math.floor(rnd(a,b+1));
const V=THREE.Vector3, Q=THREE.Quaternion, PI=Math.PI, canvas=$('#gl'), video=$('#cam');

/* ---------- renderer, textures, materials ---------- */
const renderer=new THREE.WebGLRenderer({canvas,alpha:true,antialias:true});
renderer.setPixelRatio(Math.min(devicePixelRatio,1.75));
renderer.outputEncoding=THREE.sRGBEncoding;
renderer.toneMapping=THREE.ACESFilmicToneMapping;
const scene=new THREE.Scene(), cam=new THREE.PerspectiveCamera(55,1,.05,200);
scene.add(cam,new THREE.HemisphereLight(0xffe6c0,0x4a3320,.7));
const sun=new THREE.DirectionalLight(0xfff0d0,1.3);sun.position.set(4,8,3);scene.add(sun);
function tex(n,draw){const c=document.createElement('canvas');c.width=c.height=n;draw(c.getContext('2d'),n);return new THREE.CanvasTexture(c)}
const noise=tex(128,(c,n)=>{for(let x=0;x<n;x+=2)for(let y=0;y<n;y+=2){const v=ri(120,255);c.fillStyle=`rgb(${v},${v},${v})`;c.fillRect(x,y,2,2)}});
noise.wrapS=noise.wrapT=THREE.RepeatWrapping;
const glow=tex(64,c=>{const g=c.createRadialGradient(32,32,0,32,32,32);g.addColorStop(0,'#fff');g.addColorStop(.3,'#ffb030');g.addColorStop(1,'rgba(255,80,0,0)');c.fillStyle=g;c.fillRect(0,0,64,64)});
// procedural sky used only for metal reflections
const sky=tex(64,c=>{const g=c.createLinearGradient(0,0,0,64);g.addColorStop(0,'#5d80b8');g.addColorStop(.5,'#ffe3b0');g.addColorStop(1,'#5a3b20');c.fillStyle=g;c.fillRect(0,0,64,64)});
const envScene=new THREE.Scene();
envScene.add(new THREE.Mesh(new THREE.SphereGeometry(10),new THREE.MeshBasicMaterial({map:sky,side:THREE.BackSide})));
scene.environment=new THREE.PMREMGenerator(renderer).fromScene(envScene).texture;

const mat=(color,metalness,roughness,extra)=>new THREE.MeshStandardMaterial({color,metalness,roughness,...extra});
function mesh(geo,m,parent,x=0,y=0,z=0){const o=new THREE.Mesh(geo,m);o.position.set(x,y,z);parent.add(o);return o}
const box=(w,h,d)=>new THREE.BoxGeometry(w,h,d), ball=r=>new THREE.SphereGeometry(r,14,10);
function limb(p,a,b,r,m){
  const A=new V(...a), d=new V(...b).sub(A), c=mesh(new THREE.CylinderGeometry(r,r,d.length(),10),m,p);
  c.position.copy(A).addScaledVector(d,.5);c.quaternion.setFromUnitVectors(new V(0,1,0),d.normalize());
  mesh(ball(r),m,p,...a);mesh(ball(r),m,p,...b);
}
function rim(m){m.onBeforeCompile=s=>{s.fragmentShader=s.fragmentShader.replace('#include <dithering_fragment>',
 '#include <dithering_fragment>\ngl_FragColor.rgb+=vec3(1.,.6,.25)*pow(1.-abs(dot(normal,normalize(vViewPosition))),3.)*.6;')};return m}

/* ---------- procedural noise, PBR, particles ---------- */
const hash=(x,y,z)=>{const s=Math.sin(x*127.1+y*311.7+z*74.7)*43758.5453;return s-Math.floor(s)};
function vn(x,y,z){const i=Math.floor(x),j=Math.floor(y),k=Math.floor(z),e=t=>t*t*(3-2*t),u=e(x-i),v=e(y-j),w=e(z-k),L=(a,b,t)=>a+(b-a)*t,H=(a,b,c)=>hash(i+a,j+b,k+c);
  return L(L(L(H(0,0,0),H(1,0,0),u),L(H(0,1,0),H(1,1,0),u),v),L(L(H(0,0,1),H(1,0,1),u),L(H(0,1,1),H(1,1,1),u),v),w)}
const fbm=(x,y,z=0)=>vn(x,y,z)*.55+vn(x*2.3,y*2.3,z*2.3)*.3+vn(x*5.1,y*5.1,z*5.1)*.15;
function surface(fn){const t=tex(128,(c,n)=>{const im=c.createImageData(n,n);for(let y=0;y<n;y++)for(let x=0;x<n;x++)im.data.set([...fn(x,y),255],(y*n+x)*4);c.putImageData(im,0,0)});t.wrapS=t.wrapT=THREE.MirroredRepeatWrapping;return t}
const h=(x,y)=>fbm(x/12,y/12), grey=v=>[v,v,v];
const grime=surface((x,y)=>grey(140+h(x,y)*115)), roughTex=surface((x,y)=>grey(90+fbm(x/7,y/7,3)*165));
const nrm=surface((x,y)=>[128+(h(x,y)-h(x+1,y))*700,128+(h(x,y+1)-h(x,y))*700,255]);
const pbr=(c,metal,rough)=>mat(c,metal,rough,{map:grime,roughnessMap:roughTex,normalMap:nrm,normalScale:new THREE.Vector2(.6,.6)});
const brushed=surface((x,y)=>grey(120+fbm(x/40,y/1.5,7)*135)),knurl=surface((x,y)=>[(x+y)%8<4?80:176,(x-y+128)%8<4?80:176,230]);
const N=1800,pp=new Float32Array(N*3),pc=new Float32Array(N*3),ps=new Float32Array(N),DOWN=new V(0,-.45,0);
const fx=[...Array(N)].map(()=>({l:0,v:new V(),c:new THREE.Color()})),pg=new THREE.BufferGeometry();
for(const [n,a,k] of [['position',pp,3],['tint',pc,3],['size',ps,1]])pg.setAttribute(n,new THREE.BufferAttribute(a,k));
const pm=new THREE.ShaderMaterial({uniforms:{k:{value:500}},transparent:true,depthWrite:false,blending:THREE.AdditiveBlending,
  vertexShader:'attribute float size;attribute vec3 tint;uniform float k;varying vec3 c;void main(){c=tint;vec4 m=modelViewMatrix*vec4(position,1.);gl_PointSize=min(size*k/-m.z,64.);gl_Position=projectionMatrix*m;}',
  fragmentShader:'varying vec3 c;void main(){gl_FragColor=vec4(c,smoothstep(.5,0.,length(gl_PointCoord-.5)));}'});
const cloud=new THREE.Points(pg,pm);cloud.frustumCulled=false;scene.add(cloud);
let next=0;
function emit(pos,color,size,life,spread=0,vel,g=0){const i=next=(next+1)%N,p=fx[i];p.l=p.max=life;p.s=size;p.g=g;p.c.set(color);p.v.set(rnd(-spread,spread),rnd(-spread,spread),rnd(-spread,spread));if(vel)p.v.add(vel);pos.toArray(pp,i*3)}
function burst(pos,color,n,size,life,spread,g){while(n--)emit(pos,color,size,rnd(life*.4,life),spread,null,g)}
function particles(dt){
  fx.forEach((p,i)=>{if(p.l<=0){ps[i]=0;return}p.l-=dt;p.v.y-=p.g*dt;p.v.multiplyScalar(1-1.2*dt);const f=Math.max(0,p.l/p.max),j=i*3;
    pp[j]+=p.v.x*dt;pp[j+1]+=p.v.y*dt;pp[j+2]+=p.v.z*dt;ps[i]=p.s*(.3+.7*f);pc[j]=p.c.r*f;pc[j+1]=p.c.g*f;pc[j+2]=p.c.b*f});
  for(const a of Object.values(pg.attributes))a.needsUpdate=true;
  pm.uniforms.k.value=canvas.height/2/Math.tan(cam.fov*PI/360);
}

/* ---------- Desert Eagle, red dot, hand ---------- */
const gun=new THREE.Group();cam.add(gun);
const steel=pbr(0xd0d4da,1,.45), dark=pbr(0x2a2c30,.85,.6), rubber=pbr(0x1c1c1c,0,1),
 skin=mat(0xb97e5c,0,.65,{bumpMap:noise,bumpScale:.002}), cloth=mat(0x4a5232,0,1,{bumpMap:noise,bumpScale:.006});steel.roughnessMap=brushed;rubber.normalMap=knurl;
function profile(pts,width,m){ // side view (forward, up) extruded to width
  const g=new THREE.ExtrudeGeometry(new THREE.Shape(pts.map(p=>new THREE.Vector2(...p))),{depth:width,bevelSize:.009,bevelThickness:.009,bevelSegments:4});g.attributes.uv.array.forEach((v,i,a)=>a[i]=v*5);
  g.translate(0,0,-width/2);g.rotateY(PI/2);return mesh(g,m,gun);
}
const slide=profile([[-.13,0],[.3,0],[.3,.055],[.27,.085],[-.12,.085],[-.14,.06]],.052,steel);
profile([[-.12,0],[.27,0],[.25,-.035],[.06,-.04],[-.06,-.045]],.046,steel);
profile([[-.12,0],[.02,-.02],[-.035,-.21],[-.125,-.2],[-.095,-.06]],.044,rubber);
mesh(new THREE.TorusGeometry(.033,.006,8,18),steel,gun,0,-.05,-.045).rotation.y=PI/2;
mesh(box(.008,.04,.008),dark,gun,0,-.045,-.04);
mesh(new THREE.CylinderGeometry(.015,.015,.02,14),dark,gun,0,.045,-.302).rotation.x=PI/2;
for(let i=0;i<5;i++)mesh(box(.068,.05,.005),dark,gun,0,.045,.05+i*.012);
mesh(new THREE.CylinderGeometry(.018,.026,.022,20),dark,gun,0,.099,0).scale.z=2.2;
mesh(new THREE.TorusGeometry(.03,.006,12,32),dark,gun,0,.133,0).scale.z=3;
mesh(new THREE.CircleGeometry(.027,24),new THREE.MeshBasicMaterial({color:0x66ccff,transparent:true,opacity:.12}),gun,0,.133,0);
mesh(ball(.0028),new THREE.MeshBasicMaterial({color:0xff2010}),gun,0,.132,0);
mesh(ball(1),skin,gun,.028,-.1,.085).scale.set(.028,.075,.05);
for(let i=0;i<3;i++){const y=-.075-i*.036,z=i*.012-.005,p=[[.042,y,z+.075],[.035,y,z-.008],[-.026,y,z-.012],[-.038,y-.004,z+.03]];for(let j=0;j<3;j++)limb(gun,p[j],p[j+1],.017-j*.001,skin)}
limb(gun,[.042,-.038,.07],[.04,-.035,-.012],.016,skin);limb(gun,[.04,-.035,-.012],[.012,-.048,-.048],.014,skin);
limb(gun,[.025,-.055,.11],[-.033,-.02,.075],.021,skin);limb(gun,[-.033,-.02,.075],[-.036,-.008,.02],.016,skin);
limb(gun,[.025,-.14,.11],[.09,-.25,.27],.043,skin);limb(gun,[.09,-.25,.27],[.22,-.45,.56],.064,cloth);
const muzzle=new THREE.Sprite(new THREE.SpriteMaterial({map:glow,blending:THREE.AdditiveBlending,depthWrite:false}));
muzzle.position.set(0,.045,-.37);muzzle.visible=false;gun.add(muzzle);
const mlight=new THREE.PointLight(0xffa040,0,3);mlight.position.copy(muzzle.position);gun.add(mlight);

/* ---------- menu desert ---------- */
const ground=new THREE.PlaneGeometry(140,140,70,70);ground.rotateX(-PI/2);
const gp=ground.attributes.position;
for(let i=0;i<gp.count;i++){const x=gp.getX(i),z=gp.getZ(i);gp.setY(i,Math.sin(x*.13)*Math.cos(z*.1)*1.8+Math.sin(x*.5+z*.3)*.25)}
ground.computeVertexNormals();
const desert=mesh(ground,mat(0xc48a4c,0,1,{bumpMap:noise,bumpScale:.08}),scene,0,-5,0);

/* ---------- audio (all synthesised) ---------- */
let ac,master,nbuf,muted=false;
function volume(){if(master)master.gain.value=muted?0:+$('#vol').value}
function audio(){
  if(!ac){ac=new(window.AudioContext||window.webkitAudioContext)();master=ac.createGain();const cp=ac.createDynamicsCompressor();master.connect(cp);cp.connect(ac.destination);makeSounds();
    nbuf=ac.createBuffer(1,ac.sampleRate*2,ac.sampleRate);const a=nbuf.getChannelData(0);for(let i=0;i<a.length;i++)a[i]=rnd(-1,1);
    const s=ac.createBufferSource(),f=ac.createBiquadFilter(),g=ac.createGain();s.buffer=nbuf;s.loop=true;f.frequency.value=260;g.gain.value=.12;s.connect(f);f.connect(g);g.connect(master);s.start()}
  ac.resume();volume();
}
const SFX={};
function synth(dur,fn){const sr=ac.sampleRate,b=ac.createBuffer(1,sr*dur|0,sr),a=b.getChannelData(0);let l=0;for(let i=0;i<a.length;i++){const n=rnd(-1,1);l+=(n-l)*.1;a[i]=fn(i/sr,n,l)}return b}
function play(b,delay=0){const x=ac.createBufferSource();x.buffer=b;x.connect(master);x.start(ac.currentTime+delay)}
function makeSounds(){
  const E=(t,k)=>t<0?0:Math.exp(-t*k),S=(f,t)=>Math.sin(2*PI*f*t),click=(t,f)=>t<0?0:(S(f,t)*.5+S(f*1.7,t)*.3+rnd(-.6,.6))*E(t,70);
  SFX.shot=synth(.8,(t,n,l)=>Math.tanh(3.5*(n*E(t,40)+l*3*E(t,10)+S(45+60*E(t,18),t)*E(t,9)+l*1.5*E(t-.11,12)))*.85);
  SFX.out=synth(.25,t=>click(t,1900)*.7+click(t-.07,900)*.6);
  SFX.in=synth(.25,t=>click(t,700)+S(140,t)*E(t,30)+click(t-.05,2400)*.6);
  SFX.rack=synth(.35,(t,n,l)=>click(t,1500)*.8+l*2*E(t-.02,25)+click(t-.13,2600));
  SFX.zin=synth(.2,t=>S(500+2200*t,t)*E(t,14)*.35+click(t-.1,3200)*.35);
  SFX.zout=synth(.2,t=>S(900-1500*t,t)*E(t,14)*.35+click(t-.08,2000)*.3);
  SFX.boom=synth(1.6,(t,n,l)=>Math.tanh(l*5*E(t,3.5)+n*E(t,25)+S(40+40*E(t,6),t)*E(t,3))*.9);
  for(const [k,f] of [['n',180],['g',240],['b',90],['h',130]])SFX[k]=synth(1,t=>{const w=x=>(x*t)%1*2-1;return(w(f)+w(f+2)+w(f*2)*.5)*(.65+.35*S(28,t))*.22});
}
function env(src,dur,vol,delay){const t=ac.currentTime+delay,g=ac.createGain();g.gain.setValueAtTime(vol,t);g.gain.exponentialRampToValueAtTime(.001,t+dur);src.connect(g);g.connect(master);src.start(t);src.stop(t+dur)}
function hiss(dur,freq,vol,delay=0,type='lowpass'){const s=ac.createBufferSource(),f=ac.createBiquadFilter();s.buffer=nbuf;f.type=type;f.frequency.value=freq;s.connect(f);env({connect:n=>f.connect(n),start:t=>s.start(t),stop:t=>s.stop(t)},dur,vol,delay)}
function tone(a,b,dur,vol,type='square'){const o=ac.createOscillator();o.type=type;o.frequency.setValueAtTime(a,ac.currentTime);o.frequency.exponentialRampToValueAtTime(b,ac.currentTime+dur);env(o,dur,vol,0)}

/* ---------- drones ---------- */
const TYPES={n:{hp:[20,30],dmg:[10,15],sp:.35,cd:5,col:0xff9d2e,body:0x8b8f92,s:.7,hz:110,pts:100},
 g:{hp:[30,45],dmg:[20,25],sp:.6,cd:3.6,col:0xff3b30,body:0x46523a,s:.85,hz:155,pts:200},
 h:{hp:[25,35],dmg:[12,18],col:0x2ee6ff,body:0x263c50,s:.8,hz:130,pts:150},
 b:{hp:[50,50],dmg:[35,35],sp:.45,cd:3.2,col:0xb44cff,body:0x2e2438,s:1.35,hz:65,pts:500}};
const hullGeo=new THREE.SphereGeometry(.25,40,28);
{const p=hullGeo.attributes.position,v=new V();for(let i=0;i<p.count;i++){v.fromBufferAttribute(p,i);v.multiplyScalar(1+(fbm(v.x*14,v.y*14,v.z*14)-.5)*.3);p.setXYZ(i,v.x,v.y,v.z)}hullGeo.computeVertexNormals()}
function makeDrone(k){
  const T=TYPES[k],g=new THREE.Group(),m=rim(pbr(T.body,.85,.55)),rotors=[],ring=(r,t,mt,x,y,z)=>mesh(new THREE.TorusGeometry(r,t,8,32),mt,g,x,y,z);
  mesh(hullGeo,m,g).scale.set(1,.55,1.15);
  mesh(ball(.13),dark,g,0,.1,.02).scale.set(1,.6,1.3);
  const eye=mesh(ball(.06),mat(0,0,1,{emissive:T.col}),g,0,0,.28);ring(.075,.018,dark,0,0,.27);
  const arms=k==='h'?6:4;for(let n=0;n<arms;n++){const q=(n+.5)*2*PI/arms,x=Math.cos(q)*1.41,z=Math.sin(q)*1.41;limb(g,[0,0,0],[x*.36,.03,z*.36],.022,m);ring(.15,.012,m,x*.36,.07,z*.36).rotation.x=PI/2;
    const b=mesh(ball(.13),dark,g,x*.36,.08,z*.36);b.scale.set(1,.03,.14);rotors.push(b);mesh(new THREE.CircleGeometry(.14,20),new THREE.MeshBasicMaterial({color:0xbbccdd,transparent:true,opacity:.13,depthWrite:false,side:THREE.DoubleSide}),g,x*.36,.08,z*.36).rotation.x=-PI/2}
  if(k!=='n')for(const x of[-.16,.16])limb(g,[x,-.1,0],[x,-.1,.36],.028,dark);
  if(k==='b'){ring(.56,.022,eye.material,0,0,0).rotation.x=PI/2;mesh(new THREE.ConeGeometry(.09,.25,12),m,g,0,.24,0)}
  const lamps=[0xff2020,0x20ff60].map((col,i)=>mesh(ball(.03),new THREE.MeshBasicMaterial({color:col}),g,i?.2:-.2,.1,-.14));
  const rings=k==='b'?[ring(.62,.012,eye.material,0,0,0),ring(.72,.012,eye.material,0,0,0)]:[];
  const c=document.createElement('canvas');c.width=64;c.height=8;
  const bar=new THREE.Sprite(new THREE.SpriteMaterial({map:new THREE.CanvasTexture(c)}));
  bar.scale.set(.55,.06,1);bar.position.y=.38;g.add(bar);g.scale.setScalar(T.s);
  return{g,T,k,rotors,eye,bar,c,lamps,rings};
}
function drawBar(d){const x=d.c.getContext('2d');x.fillStyle='#111';x.fillRect(0,0,64,8);x.fillStyle='#65e04a';x.fillRect(1,1,62*Math.max(0,d.hp)/d.max,6);d.bar.material.map.needsUpdate=true}
const preview=makeDrone('b');preview.g.position.set(2.4,1,-6);preview.bar.visible=false;scene.add(preview.g);

/* ---------- state ---------- */
const MAG=25;
let beat=2,turn=0,ranks=0;
let state='menu',drones=[],shots=[],parts=[],queue=[],hp,mag,res,score,kills,wave,spawnT,reloading=0,recoil=0,flashT=0,hurt=0,clock=0,last=-1,firing=false,scoped=false,msgT=0,hitT=0;
function msg(t){$('#msg').textContent=t;msgT=2.5}
function ui(){
  $('#info').textContent=`Wave ${wave}   Score ${score}   Destroyed ${kills}   Sensor: ${sensor||'none'}`;
  $('#hp span').textContent=`HP ${hp} / 500`;$('#hp b').style.width=hp/5+'%';
  $('#rounds').innerHTML='<i></i>'.repeat(mag);
  $('#ammo span').textContent=reloading>0?'Reloading…':`${mag} loaded, ${res} spare`;
}
function setScope(v){if(ac&&v!==scoped)play(v?SFX.zin:SFX.zout);scoped=v;document.body.classList.toggle('scoped',v)}
function show(id,v=true){$('#'+id).hidden=!v}
function remove(o){o.parent&&o.parent.remove(o)}
function dropDrone(d){remove(d.g);d.osc.stop();d.g.traverse(o=>{if(o.isMesh&&o.geometry!==hullGeo)o.geometry.dispose()})}
function explode(d){
  const c=d.g.position,v=new V(),P=hullGeo.attributes.position;d.g.updateMatrixWorld();
  for(let i=0;i<P.count;i+=4){v.fromBufferAttribute(P,i).applyMatrix4(d.g.children[0].matrixWorld);emit(v,i%8?d.T.col:0xffe0a0,.07,rnd(.6,1.4),.4,v.clone().sub(c).multiplyScalar(6),2.5)}
  burst(c,0xff7a18,90,.35,.6,1.6);burst(c,0xfff2c0,60,.08,1.3,5,3);burst(c,0x44444c,40,.45,1.7,.7,-.3);
  for(let i=0;i<60;i++){const a=i*PI/30;emit(c,0xffb050,.1,.45,0,v.set(Math.cos(a)*5,0,Math.sin(a)*5))}
}
function nextWave(){
  wave++;if(wave>1)res+=50;
  queue=[];for(let sec=0;sec<6;sec++){const n=ri(3,4);for(let i=0;i<n;i++){const t=queue.length;
    queue.push({sec,a:(sec+(i+rnd(.2,.8))/n)*PI/3,k:wave%3===0&&t===0?'b':t%5===3?'h':wave>1&&Math.random()<Math.min(wave*.08,.5)?'g':'n'})}}
  spawnT=1.5;msg('Wave '+wave);ui();
}
function spawn({k,a,sec}){
  const d=makeDrone(k),T=d.T,tier=ranks++%3,r=[4.5,8,13][tier]*rnd(.92,1.08);
  d.a=a;d.sec=sec;d.s=T.s*[1.2,1,.95][tier];
  d.home=new V(Math.sin(a)*r,r*rnd(-.05,.16),-Math.cos(a)*r);d.g.position.copy(d.home);
  d.max=d.hp=ri(...T.hp);d.t=rnd(0,6);d.age=0;d.cd=T.cd*rnd(.8,1.4);
  d.pat=k==='n'?ri(0,2):k==='g'?ri(1,3):3;drawBar(d);
  d.osc=ac.createBufferSource();d.osc.buffer=SFX[k];d.osc.loop=true;d.gain=ac.createGain();d.gain.gain.value=0;
  d.pan=ac.createStereoPanner?ac.createStereoPanner():ac.createGain();d.osc.connect(d.gain);d.gain.connect(d.pan);d.pan.connect(master);d.osc.start();
  scene.add(d.g);drones.push(d);
}
function spark(parent,pos,vel,geo,m,life,grav){const o=mesh(geo,m,parent);o.position.copy(pos);parts.push({o,v:vel,l:life,g:grav})}
const chip=box(.07,.03,.05), fire3=mat(0x222222,.6,.5,{emissive:0xff6a10}), brass=mat(0xd9a63c,1,.3), shell=new THREE.CylinderGeometry(.008,.008,.035,8), orb=ball(.03), orbM=new THREE.MeshBasicMaterial({color:0xff3a20});

function reload(){if(state!=='play'||reloading>0||mag===MAG||!res)return;reloading=.8;play(SFX.out);play(SFX.in,.35);play(SFX.rack,.6);ui()}
const ray=new THREE.Raycaster();
function fire(){
  if(state!=='play'||reloading>0||clock-last<.32)return;last=clock;
  if(!mag){hiss(.03,4000,.4,0,'highpass');if(res)reload();else msg('Out of ammunition');return}
  mag--;recoil=1;flashT=.06;navigator.vibrate?.(35);if(!mag)setTimeout(reload,150);muzzle.scale.setScalar(rnd(.12,.2));muzzle.material.rotation=rnd(0,6);
  play(SFX.shot);
  spark(cam,gun.position.clone().add(new V(.03,.06,0)),new V(rnd(.5,1),rnd(.5,.9),rnd(0,.3)),shell,brass,.7,3);
  const sp=scoped?0:.012;cam.updateMatrixWorld();ray.setFromCamera({x:rnd(-sp,sp),y:rnd(-sp,sp)},cam);
  const d=drones.filter(d=>d.g.visible&&ray.ray.distanceToPoint(d.g.position)<Math.max(.32,.48*d.s)).sort((a,b)=>a.g.position.length()-b.g.position.length())[0];
  const from=muzzle.getWorldPosition(new V()),to=ray.ray.at(d?d.g.position.length():10,new V());for(let i=2;i<15;i++)emit(from.clone().lerp(to,i/15),0xffd27a,.025,.06+i*.008);
  if(d){
    const dm=ri(10,15);d.hp-=dm;d.flinch=.15;drawBar(d);hitT=.15;tone(1500,300,.1,.3,'triangle');
    const p=d.g.position.clone().project(cam),n=document.createElement('div');n.className='num';n.textContent=dm;
    n.style.left=(p.x+1)*innerWidth/2+'px';n.style.top=(1-p.y)*innerHeight/2+'px';$('#nums').append(n);setTimeout(()=>n.remove(),800);
    burst(d.g.position,0xffc060,14,.06,.45,1.8,3);
    if(d.hp<=0){explode(d);dropDrone(d);drones=drones.filter(x=>x!==d);score+=d.T.pts;kills++;res+=4;play(SFX.boom)}
  }
  ui();
}

/* ---------- orientation ---------- */
const dq=new Q(),off=new Q(),eu=new THREE.Euler(),q0=new Q(),q1=new Q(-Math.SQRT1_2,0,0,Math.SQRT1_2);
let sensor='',gyro=false,needCenter=true,yaw=0,pitch=0,drag=null;
function recenter(){yaw=pitch=0;if(!gyro)return;const f=new V(0,0,-1).applyQuaternion(dq);off.setFromAxisAngle(new V(0,1,0),Math.atan2(f.x,-f.z));needCenter=false}
let nat=false,trim=0;const mx=new THREE.Matrix4();
window.nativeTurn=(m,g,l)=>{ // Android app: rotation matrix in screen axes (east, north, up)
  nat=true;gyro=true;sensor=g?'gyro':'compass';lens=l;
  mx.set(m[0],m[1],m[2],0, m[6],m[7],m[8],0, -m[3],-m[4],-m[5],0, 0,0,0,1);
  dq.setFromRotationMatrix(mx);if(needCenter)recenter();
};
function onTurn(e){
  if(nat||e.alpha==null||e.beta==null)return;const abs=e.type==='deviceorientationabsolute';if(abs&&sensor==='gyro')return;
  if(!abs&&sensor!=='gyro')needCenter=true;sensor=abs?'compass':'gyro';
  const d=PI/180,o=((screen.orientation&&screen.orientation.angle)??window.orientation??0)*d;
  eu.set(e.beta*d,e.alpha*d,-e.gamma*d,'YXZ');dq.setFromEuler(eu).multiply(q1).multiply(q0.setFromAxisAngle(new V(0,0,1),-o));
  gyro=true;if(needCenter)recenter();
}
addEventListener('deviceorientation',onTurn);addEventListener('deviceorientationabsolute',onTurn);
const aim=new Q(),kick=new Q(),AX=new V(1,0,0);

/* ---------- flow ---------- */
function reset(){
  drones.forEach(dropDrone);shots.forEach(s=>remove(s.o));parts.forEach(p=>remove(p.o));drones=[];shots=[];parts=[];
  fx.forEach(p=>p.l=0);beat=2;turn=ranks=0;aim.identity();hp=500;mag=MAG;res=200;score=kills=wave=reloading=0;firing=false;needCenter=true;setScope(false);
  ['menu','over','pause'].forEach(i=>show(i,false));show('hud');document.body.classList.remove('home');
  desert.visible=false;remove(preview.g);state='play';recenter();nextWave();
}
async function start(){
  audio();let motion=true;
  try{
    if(window.DeviceOrientationEvent&&DeviceOrientationEvent.requestPermission)motion=await DeviceOrientationEvent.requestPermission().catch(()=>'denied')==='granted';
    document.documentElement.requestFullscreen?.().then(()=>screen.orientation?.lock?.('landscape')).catch(()=>{});
    if(!navigator.mediaDevices?.getUserMedia)throw new Error('This page cannot reach the camera. Open it in Chrome over https.');
    if(!video.srcObject)video.srcObject=await navigator.mediaDevices.getUserMedia({video:{facingMode:{ideal:'environment'},width:{ideal:1280},height:{ideal:720}},audio:false});
    await video.play();
  }catch(e){
    $('#why').textContent=e.name==='NotAllowedError'?'Camera permission was denied.':e.name==='NotFoundError'?'No camera was found on this device.':e.message;
    show('error');return;
  }
  reset();
  setTimeout(()=>{ui();if(sensor!=='gyro')msg('No gyroscope: drones cannot stay fixed')},1500);
}
navigator.xr?.isSessionSupported('immersive-ar').then(ok=>$('#xr').hidden=!ok).catch(()=>{});
$('#xr').onclick=async()=>{audio();try{
    const ses=await navigator.xr.requestSession('immersive-ar',{requiredFeatures:['local','dom-overlay'],domOverlay:{root:document.body}});
    renderer.xr.enabled=true;renderer.xr.setReferenceSpaceType('local');await renderer.xr.setSession(ses);
    ses.addEventListener('end',()=>{document.body.classList.remove('xr');renderer.xr.enabled=false;cam.position.set(0,0,0);goHome()});
    document.body.classList.add('xr');reset();
  }catch(e){$('#why').textContent='AR tracking could not start: '+e.message;show('error')}};
function goHome(){
  renderer.xr.getSession()?.end().catch(()=>{});
  state='menu';firing=false;setScope(false);
  drones.forEach(dropDrone);shots.forEach(x=>remove(x.o));parts.forEach(p=>remove(p.o));drones=[];shots=[];parts=[];queue=[];
  fx.forEach(p=>p.l=0);particles(0);
  ['hud','pause','over'].forEach(i=>show(i,false));show('menu');$('#nums').innerHTML='';$('#flash').style.opacity=0;
  video.srcObject?.getTracks().forEach(t=>t.stop());video.srcObject=null;
  document.body.classList.add('home');desert.visible=true;scene.add(preview.g);
  cam.quaternion.identity();cam.fov=55;cam.updateProjectionMatrix();
  gun.visible=true;gun.scale.set(1,1,1);slide.position.z=0;muzzle.visible=false;mlight.intensity=0;
}
document.querySelectorAll('.tohome').forEach(b=>b.onclick=goHome);
document.querySelectorAll('.size').forEach(i=>{const n=i.dataset.v,set=()=>document.documentElement.style.setProperty('--'+n,i.value);
  try{i.value=localStorage.getItem('adw-'+n)||1}catch(e){}set();
  i.oninput=()=>{set();try{localStorage.setItem('adw-'+n,i.value)}catch(e){}}});
function pause(){if(state!=='play')return;state='pause';firing=false;setScope(false);show('pause')}
function gameOver(){state='over';firing=false;setScope(false);tone(320,50,1.8,.5,'sawtooth');$('#final').textContent=`Score ${score}. ${kills} drones destroyed. Reached wave ${wave}.`;show('hud',false);show('over')}
$('#play').onclick=start;$('#retry').onclick=()=>{show('error',false);start()};
$('#pauseBtn').onclick=pause;$('#resume').onclick=()=>{show('pause',false);state='play';ac.resume()};
document.querySelectorAll('.restart').forEach(b=>b.onclick=reset);
document.querySelectorAll('[data-open]').forEach(b=>b.onclick=()=>show('settings'));
$('#close').onclick=()=>show('settings',false);$('#vol').oninput=volume;
document.querySelectorAll('.snd').forEach(b=>b.onclick=()=>{muted=!muted;document.querySelectorAll('.snd').forEach(x=>x.textContent=muted?'Sound off':'Sound on');volume()});
$('#center').onclick=()=>{recenter();msg('Recentered')};$('#reload').onclick=reload;
const fb=$('#fire'),sb=$('#scope');let was,downAt;
fb.onpointerdown=e=>{e.preventDefault();fb.setPointerCapture(e.pointerId);firing=true;fire()};
fb.onpointerup=fb.onpointercancel=fb.onlostpointercapture=()=>firing=false;
sb.onpointerdown=e=>{e.preventDefault();sb.setPointerCapture(e.pointerId);was=scoped;downAt=performance.now();setScope(true)};
sb.onpointerup=()=>setScope(performance.now()-downAt<250?!was:false);
sb.onpointercancel=()=>setScope(false);
addEventListener('contextmenu',e=>e.preventDefault());
document.addEventListener('visibilitychange',()=>{if(document.hidden)pause()});
let lens=66,baseFov=55;
function match(){const w=video.videoWidth,h=video.videoHeight;if(!w)return;
  const f=Math.max(w,h)/2/Math.tan((lens+trim)*PI/360)*Math.max(innerWidth/w,innerHeight/h);baseFov=2*Math.atan(innerHeight/2/f)*180/PI}
document.querySelectorAll('[data-l]').forEach(b=>b.onclick=()=>{trim+=Number(b.dataset.l);msg('Lens '+Math.round(lens+trim))});
function resize(){renderer.setSize(innerWidth,innerHeight,false);cam.aspect=innerWidth/innerHeight;cam.updateProjectionMatrix()}
addEventListener('resize',resize);resize();

/* ---------- loop ---------- */
function update(dt){
  clock+=dt;if(firing)fire();
  if(reloading>0&&(reloading-=dt)<=0){const n=Math.min(MAG-mag,res);mag+=n;res-=n;ui()}
  if(queue.length){if((spawnT-=dt)<=0){spawn(queue.shift());spawnT=.08}}else if(!drones.length)nextWave();
  
  if(gyro&&!renderer.xr.isPresenting){const goal=off.clone().multiply(dq),rate=(sensor==='compass'?3:6)+600*aim.angleTo(goal);aim.slerp(goal,1-Math.exp(-rate*dt));cam.quaternion.copy(aim)}
  const fw=cam.getWorldDirection(new V()),view=Math.floor((Math.atan2(fw.x,-fw.z)+2*PI)%(2*PI)/(PI/3))%6;
  beat-=dt;const live=drones.filter(d=>d.age>.7&&d.g.visible),gunner=live[turn%live.length];
  for(const d of drones){
    const sway=Math.sin(clock*.6+d.a*7)*.25;
    d.g.position.set(d.home.x+Math.cos(d.a)*sway,d.home.y+Math.sin(clock*.9+d.a*5)*.1,d.home.z+Math.sin(d.a)*sway);
    d.g.visible=(d.sec-view+7)%6<3;
    if(!d.seen&&d.g.visible){const q=d.g.position.clone().project(cam);if(q.z<1&&Math.abs(q.x)<1&&Math.abs(q.y)<1){d.seen=true;burst(d.g.position,d.T.col,60,.1,.9,1.5)}}
    if(d.seen)d.age+=dt;d.flinch=Math.max(0,(d.flinch||0)-dt);
    const b=Math.min(1,d.age*1.5)-1;
    d.g.lookAt(0,0,0);d.g.rotateY(Math.max(0,.8-d.age)*9);d.g.rotateZ(d.flinch*3);
    d.g.scale.setScalar(d.s*Math.max(.01,1+2.7*b*b*b+1.7*b*b));
    d.rotors.forEach(r=>r.rotation.y+=dt*45);
    d.lamps.forEach((l,i)=>l.visible=(clock*1.5+d.a+i*.5)%1<.5);
    d.rings.forEach((o,i)=>o.rotation[i?'y':'x']+=dt*(i?2.4:1.7));
    if(d===gunner&&beat<.7){const o=new V(rnd(-1,1),rnd(-1,1),rnd(-1,1)).multiplyScalar(.35*d.s);emit(d.eye.getWorldPosition(new V()).add(o),d.T.col,.07,.25,0,o.multiplyScalar(-4))}
    if(d.hp<d.max/2&&Math.random()<dt*14)emit(d.g.position,0x777780,.22*d.s,.9,.15,new V(0,.6,0));
    d.eye.material.emissiveIntensity=d===gunner&&beat<.7?2+Math.sin(clock*30)*2:1;
    if(d.seen&&d.g.visible&&Math.random()<dt*25)emit(new V(d.g.position.x,d.g.position.y-.08*d.s,d.g.position.z),d.T.col,.07*d.s,.45,.04,DOWN);
  }
  if(beat<=0){beat=2;if(gunner){turn++;const o=mesh(orb,orbM,scene);shots.push({o,from:gunner.g.position.clone(),t:0,dmg:ri(...gunner.T.dmg)});tone(900,180,.45,.2,'sawtooth')}}
  for(const s of shots){
    s.t+=dt/1.7;s.o.position.copy(s.from).multiplyScalar(1-s.t);emit(s.o.position,0xff4a18,.13,.35,.06);emit(s.o.position,0xffd890,.2,.04);
    if(s.t>=.93){s.done=true;remove(s.o);hp=Math.max(0,hp-s.dmg);hurt=1;navigator.vibrate?.(90);hiss(.2,900,.7);ui()}
  }
  shots=shots.filter(s=>!s.done);
  if(hp<=0)return gameOver();
  // off-screen threat arrow
  const d=drones.find(x=>!x.seen)||drones[0];let a='';
  if(d){const v=d.g.position.clone().applyMatrix4(cam.matrixWorldInverse),s=d.g.position.clone().project(cam);
    if(v.z>0||Math.abs(s.x)>.95||Math.abs(s.y)>.95)a=Math.abs(v.x)>Math.abs(v.y)||v.z>0?(v.x<0?'◀':'▶'):(v.y<0?'▼':'▲');
    $('#arrow').style.left=v.x<0?'28%':'68%'}
  $('#arrow').textContent=a;
}
let prev=0;
renderer.setAnimationLoop(ms=>{
  const dt=Math.max(0,Math.min((ms-prev)/1000,.05));prev=ms;
  if(renderer.xr.isPresenting){const x=renderer.xr.getCamera(cam);x.matrixWorld.decompose(cam.position,cam.quaternion,cam.scale);cam.updateMatrixWorld(true);cam.matrixWorldInverse.copy(cam.matrixWorld).invert();
    cam.projectionMatrix.copy(x.projectionMatrix);cam.projectionMatrixInverse.copy(x.projectionMatrixInverse);cam.fov=Math.atan(1/x.projectionMatrix.elements[5])*360/PI}
  if(state==='menu'){
    gun.position.set(.22,-.08,-.65);gun.rotation.set(.1,1.2+Math.sin(ms/1400)*.5,0);
    preview.g.position.y=1+Math.sin(ms/600)*.2;preview.g.rotation.y=ms/2000;preview.rotors.forEach(r=>r.rotation.y+=dt*40);preview.rings.forEach((o,i)=>o.rotation[i?'y':'x']+=dt*2);
  }else{
    if(state==='play')update(dt);
    if(state!=='pause'){
      recoil*=Math.exp(-9*dt);
      match();const zoom=Math.atan(Math.tan(baseFov*PI/360)/2.5)*360/PI;
      cam.fov+=((renderer.xr.isPresenting?cam.fov:scoped?zoom:baseFov)-cam.fov)*Math.min(1,dt*14);renderer.xr.isPresenting||cam.updateProjectionMatrix();
      const k=Math.tan(cam.fov*PI/360)/.5206;gun.visible=!scoped;gun.scale.set(k,k,1);
      gun.position.set(.2*k,(-.13+recoil*.025-(reloading>0?.09:0))*k,-.55+recoil*.12);
      gun.rotation.set(recoil*.55,.09,reloading>0?.7:0);slide.position.z=recoil*.07;
      video.style.transform=`scale(${Math.tan(baseFov*PI/360)/Math.tan(cam.fov*PI/360)})`;
      $('#lensfx').style.transform=`translateY(${-recoil*16}px) scale(${1+recoil*.04})`;
      flashT-=dt;muzzle.visible=flashT>0;mlight.intensity=muzzle.visible?4:0;
      for(const p of parts){p.l-=dt;p.v.y-=p.g*dt;p.o.position.addScaledVector(p.v,dt);p.o.rotation.x+=dt*9;if(p.l<=0)remove(p.o)}
      parts=parts.filter(p=>p.l>0);particles(dt);
      hurt=Math.max(0,hurt-dt*1.6);$('#flash').style.opacity=hurt;
      if((msgT-=dt)<=0)$('#msg').textContent='';
      $('#cross').classList.toggle('hit',(hitT-=dt)>0);
    }
  }
  for(const d of drones){
    const v=d.g.position.clone().applyMatrix4(cam.matrixWorldInverse);
    d.gain.gain.value=state==='play'&&d.g.visible?.8/Math.max(3,v.length()):0;
    if(d.pan.pan)d.pan.pan.value=Math.max(-1,Math.min(1,v.x/5));
  }
  renderer.render(scene,cam);
});
