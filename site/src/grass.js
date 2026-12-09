// Every ribbon is a blade of grass, computed in the vertex shader. The field starts cut at one height and grows on from there.
function Grass(cv) {
  // a computer that would draw this on its processor gets the still of flat.js
  const gl = cv.getContext('webgl2', { alpha: true, premultipliedAlpha: true, antialias: false, powerPreference: 'high-performance', failIfMajorPerformanceCaveat: true });
  if (!gl) return null;
  const VS = `#version 300 es
precision highp float;
layout(location=0) in vec4 a;   // screen x 0..1, depth, random, random
layout(location=1) in vec4 b;   // length, half width, lean, curl
layout(location=2) in vec4 c;   // curl power, -, -, kind (0 field, 1 the long blade)
uniform vec2 R; uniform vec4 V; // V: horizon y, focal length, eye height, cut height
uniform vec4 Q, P;              // Q: window rect; P: pointer xy, strength, camera x
uniform float T, S, RUN, DEEP, LOW; // RUN: how long it has been growing
out vec2 q; out float w; out vec4 m; out vec3 n, nn, ac; flat out vec2 id;
float grown(float t, float cut){
  float d=abs(a.x-.6)*.55+a.z*.3, e=max(0.,t-d)/(c.w>.5?1.1:.8);
  return mix(cut, 1., 1.-exp(-3.2*e)*(cos(e*2.6)+.35*sin(e*2.6)));
}
void main(){
  float z=a.y, L=b.x, W=R.x/V.y*z;
  // low in front of the window and under the words, tall at the right
  vec2 root=vec2((a.x-.5)*W, 0.);
  float sx=a.x*R.x, lean=b.z, bend=b.w;
  if (c.w<.5) {
    L*=mix(LOW,1.,smoothstep(.40,.95,a.x+.05*sin(a.x*21.)));
    if (z<DEEP+1. && sx>Q.x-240. && sx<Q.x+40.) bend=-abs(bend)*.5; if (z<DEEP+1. && sx>Q.z-40. && sx<Q.z+260.) { bend=abs(bend)*.6; lean=abs(lean); }
    if (z<DEEP && sx>Q.x-80. && sx<Q.z+30.) { float top=(V.x-(Q.w-16.-50.*a.w*a.z))/V.y*z+V.z; L=min(L,max(top,V.w+.02+.03*a.z)*1.06); }
  }
  const int N=18; float ds=1./float(N);
  // where this blade meets the cut, standing still
  float cut=1.; { float y=0.; for(int i=0;i<N;i++){ float s=(float(i)+.5)*ds, dy=cos(lean+bend*pow(s,c.x))*L*ds; if(y+dy>V.w){ cut=(float(i)+(V.w-y)/dy)*ds; break; } y+=dy; } }
  float len=grown(RUN,cut);
  float f=float(gl_VertexID>>1)/S, side=float(gl_VertexID&1)*2.-1., s=f*len;
  // wind: a slow gust that crosses the field, and a flutter
  float gx=fract(T*.105+.12)*2.1-.5-(a.x+z*.035+.05*sin(z*2.+a.x*9.)), gust=exp(-gx*gx*(gx>0.?22.:90.)), sway=sin(a.x*5.+z*.35-T*.9)*.5+.5;
  float wind=(c.w>.5 ? .035*sin(T*.8)+.012*sin(T*1.9) : -(.03+.12*sway*sway)+.42*gust+.04*sin(T*(1.6+a.z)+a.w*40.));
  vec2 sc0=vec2(sx,V.x-(L*.7-V.z)*V.y/z); float pd=(sc0.x-P.x)/130.; 
  if (c.w<.5) wind+=P.z*sign(pd)*exp(-pd*pd)*exp(-pow((sc0.y-P.y)/260.,2.))*.75*(z<DEEP && sx>Q.x-80. && sx<Q.z+30. ? .2 : 1.);
  vec2 p=root, d=vec2(0,1); float h=s/float(N), an=0.;
  for(int i=0;i<N;i++){ float t=(float(i)+.5)*h; an=lean+bend*pow(t,c.x)+wind*t*1.4; d=vec2(sin(an),cos(an)); p+=d*L*h; }
  float wide=b.y*(c.w>.5 ? (.62+.38*smoothstep(0.,.45,s))*pow(clamp(1.-s*s,0.,1.),.85)*1.12 : (.6+.4*smoothstep(0.,.35,s))*pow(clamp(1.-s*s,0.,1.),.8));
  if (s>cut) wide=min(wide,b.y*pow(clamp((len-s)/.3,0.,1.),.75)*1.2);
  float tw=a.w*6.28+s*(1.2+a.z*1.6), face=c.w>.5?1.:.38+.62*abs(cos(tw));
  vec2 o=vec2(d.y,-d.x)*wide*face*side;
  w=p.y+o.y;
  p+=o;
  float th=c.w>.5 ? -.35+s*.9 : tw; ac=vec3(d.y*cos(th),-d.x*cos(th),sin(th)); nn=vec3(-d.y*sin(th),d.x*sin(th)+.25*s,cos(th));
  vec2 sp=vec2(R.x*.5+V.y*(p.x-P.w*(1./z-.12)*z*.0-P.w)/z, V.x-V.y*(p.y-V.z)/z);
  gl_Position=vec4(sp.x/R.x*2.-1.,1.-sp.y/R.y*2.,0,1);
  float px=wide*face*V.y/z;                                  // half width in pixels
  q=vec2(side*px, s*L*V.y/z);
  n=vec3(px, b.y*V.y/z, (len-s)*L*V.y/z);
  m=vec4(gust, side*(cos(tw)>0.?1.:-1.), sp);
  id=vec2(a.z, c.w>.5?-z:z);
}`;
  const FS = `#version 300 es
precision highp float;
in vec2 q; in float w; in vec4 m; in vec3 n, nn, ac; flat in vec2 id; out vec4 o;
uniform vec2 R; uniform vec4 Q; uniform float DARK, DEEP, T, DPR, RUN;
uniform vec3 FOG; uniform vec4 C;
void main(){
  float z=abs(id.y), big=step(id.y,0.);
  vec2 fc=abs(m.zw-(C.xy+C.zw)*.5)-(C.zw-C.xy)*.5+28.; float frame=big>.5&&m.w<C.y+28. ? 1. : smoothstep(.5,-.5,length(max(fc,0.))+min(max(fc.x,fc.y),0.)-28.);
  if (frame<=0.) discard;
  // behind the window
  vec2 hs=(Q.zw-Q.xy)*.5, c0=abs(m.zw-(Q.xy+Q.zw)*.5)-hs+14.; float box=length(max(c0,0.))+min(max(c0.x,c0.y),0.)-14.;
  if (z>DEEP && box<0.) discard;
  float clearOf=big>.5||box>0. ? 1. : smoothstep(Q.w-70.,Q.w-58.,m.w);   // never over the buttons
  float blur=big>.5?.0:clamp((1.42-z)*16.,0.,4.)+clamp((z-5.)*.12,0.,.7);   // out of focus, very near and far away
  float edge=smoothstep(-blur-.5/DPR,blur+.5/DPR,n.x-abs(q.x))*clamp(n.x*DPR*1.6,0.,1.);
  float far=1.-exp(-max(0.,z-1.5)*.23), up=clamp((w-.10)/.85,0.,1.2), gust=m.x, u=n.x>.01?q.x/n.x:0.;
  float sheen=.5+.5*sin(q.y*.0042-T*.9); sheen*=sheen; sheen*=sheen; sheen*=sheen;
  float fresh=exp(-n.z/60.)*exp(-RUN*.7);
  // the leaf: a shallow V with ribs, lit from behind by a low sun (or the moon)
  float rib=big>.5 ? sin(u*46.)*.5+sin(u*19.)*.5 : sin(u*15.)*smoothstep(3.,8.,n.x), fold=big>.5?.75:.5;
  vec3 N=normalize(nn+ac*(u*.35+sign(u)*fold*smoothstep(0.,.12,abs(u))+rib*.10)); float face=sign(N.z+.0001); N*=face;
  vec3 Ls=normalize(vec3(.62,.62,-.46)), Lk=normalize(vec3(-.35,.75,.6)), Hv=normalize(normalize(vec3(.75,.55,.5))+vec3(0,0,1));
  float back=pow(clamp(dot(-N,Ls)*.5+.5,0.,1.),1.6), front=clamp(dot(N,Lk)*.5+.5,0.,1.), spec=pow(max(dot(N,Hv),0.),big>.5?26.:38.);
  float ao=mix(.10,1.,smoothstep(0.,.92,up))*(big>.5?1.:mix(.72,1.,fract(id.x*7.3))), mid=exp(-u*u*(big>.5?420.:90.))*smoothstep(3.,9.,n.x);
  float dry=smoothstep(.80,.97,fract(id.x*13.7))*(1.-big), tipDry=(1.-big)*step(.45,fract(id.x*5.1))*exp(-n.z/22.)*.75;
  vec3 col;
  if (DARK>.5) {
    vec3 leaf=mix(vec3(.030,.062,.044),vec3(.060,.092,.046),fract(id.x*3.7));
    vec3 body=leaf*(.18+front*.55)*ao+vec3(.13,.22,.19)*back*back*ao+vec3(.42,.55,.52)*spec*ao*.34;
    vec3 pen=vec3(.60,.78,.56)*(.12+.85*ao*smoothstep(.2,.95,up))*(.55+.45*fract(id.x*11.));
    if (big>.5) { body=vec3(.050,.088,.044)*(.35+front)+vec3(.13,.20,.12)*back*back+vec3(.45,.56,.46)*spec*.35; pen=vec3(.74,.90,.62)*(.55+.45*smoothstep(.1,1.,up)); gust=max(gust*.6,sheen); }
    body+=vec3(.10,.19,.08)*gust*ao; pen=mix(pen*1.15,vec3(1.,1.04,.86),clamp(gust*(.55+ao)+fresh,0.,1.)); pen+=vec3(.5,.7,.3)*max(gust-.6,0.)*ao; body+=vec3(.30,.42,.15)*fresh+mid*.03;
    body=mix(body,FOG*1.15,far*.92); pen=mix(pen,FOG*2.2,far*.72*(1.-gust*.8));
    col=mix(body,pen,big>.5 ? .16+.10*rib+.22*mid : .34+.10*rib); // moonlight on the ribs
  } else {
    vec3 leaf=mix(vec3(.088,.165,.068),vec3(.185,.245,.095),fract(id.x*3.7)); leaf=mix(leaf,vec3(.40,.36,.21),dry*.75+tipDry);
    if (big>.5) leaf=mix(vec3(.070,.120,.040),vec3(.135,.195,.062),smoothstep(0.,1.1,w))*(u>0.?.82:1.);
    vec3 c=leaf*(.30+front*1.05)*ao+leaf*vec3(2.5,2.3,1.35)*back*ao*(big>.5?.62:.92)+vec3(.80,.90,.95)*spec*ao*(big>.5?.16:.42)+leaf*mid*(big>.5?2.2:.5);
    c+=vec3(.42,.46,.26)*(big>.5?max(gust*.3,sheen*.26):gust*.62*ao)+vec3(.50,.62,.16)*fresh;
    c=c/(c+.62)*1.42; c=pow(max(c,0.),vec3(.88));                                  // film curve
    col=mix(c,FOG,far);
  }
  // the window's shadow on the grass behind it
  if (z>DEEP) col*=1.-.34*exp(-max(0.,box-2.)/26.)*(DARK>.5?.8:.6);
  float al=frame*clearOf*edge;
  o=vec4(col*al,al);
}`;
  const prog = (v, f) => {
    const p = gl.createProgram();
    for (const [t, s] of [[gl.VERTEX_SHADER, v], [gl.FRAGMENT_SHADER, f]]) { const x = gl.createShader(t); gl.shaderSource(x, s); gl.compileShader(x); gl.attachShader(p, x); if (!gl.getShaderParameter(x, gl.COMPILE_STATUS)) throw Error(gl.getShaderInfoLog(x)); }
    gl.linkProgram(p); if (!gl.getProgramParameter(p, gl.LINK_STATUS)) throw Error(gl.getProgramInfoLog(p));
    const at = {}; return { p, u: k => at[k] ??= gl.getUniformLocation(p, k) };
  };
  const field = prog(VS, FS);
  const buf = gl.createBuffer(); let total = 0, heroAt = 0, W = 0, H = 0, dpr = 1, L;
  gl.bindBuffer(gl.ARRAY_BUFFER, buf);
  const point = first => [0, 1, 2].forEach(i => { gl.enableVertexAttribArray(i); gl.vertexAttribPointer(i, 4, gl.FLOAT, false, 48, first * 48 + i * 16); gl.vertexAttribDivisor(i, 1); });
  const seed = () => { let s = 7; const r = () => (s = s * 16807 % 2147483647) / 2147483647;
    const rows = [], n = Math.round(L.blades);
    for (let i = 0; i < n; i++) { const t = (i + r()) / n, z = L.near + (L.far - L.near) * Math.pow(1 - t, 1.9);
      rows.push([r() * 1.16 - .08, z, r(), r(), (.70 + r() * .56), (.0075 + r() * r() * .017) * Math.min(1.7, .8 + z * .12), (r() - .5) * .34, (r() - .54) * (1.1 + r() * 1.6), 1.5 + r() * 1.4, 0, 0, 0]); }
    L.long.forEach(h => rows.push([h.x, h.z, .8, .2, h.len, h.w, h.lean, h.curl, h.pow, 0, 0, 1]));
    rows.sort((p, q) => q[1] - p[1]); heroAt = rows.map((v, i) => v[11] ? i : -1).filter(i => i >= 0); total = rows.length;
    gl.bufferData(gl.ARRAY_BUFFER, new Float32Array(rows.flat()), gl.STATIC_DRAW); };
  gl.enable(gl.BLEND); gl.blendFunc(gl.ONE, gl.ONE_MINUS_SRC_ALPHA);
  return {
    size(w, h, ratio, layout) { const again = !L || JSON.stringify(L) !== JSON.stringify(layout); W = w; H = h; dpr = ratio; L = layout; cv.width = Math.round(w * dpr); cv.height = Math.round(h * dpr); if (again) seed(); },
    // s: clock, growing since, pointer, theme
    draw(s) {
      gl.viewport(0, 0, cv.width, cv.height); gl.clearColor(0, 0, 0, 0); gl.clear(gl.COLOR_BUFFER_BIT); gl.useProgram(field.p);
      const u = field.u, f = (k, ...v) => gl['uniform' + v.length + 'f'](u(k), ...v);
      f('R', W, H); f('V', L.horizon, L.focal, L.eye, L.cut); f('Q', ...L.win); f('C', ...L.frame); f('P', s.px, s.py, s.ps, s.cam); f('RUN', s.run); f('T', s.t);
      f('DEEP', L.deep); f('LOW', L.low); f('DARK', s.dark ? 1 : 0); f('DPR', dpr); f('FOG', ...s.fog);
      const run = (from, to, seg) => { if (to <= from) return; f('S', seg); point(from); gl.drawArraysInstanced(gl.TRIANGLE_STRIP, 0, (seg + 1) * 2, to - from); };
      let i = 0; for (const h of heroAt) { run(i, h, L.seg); run(h, h + 1, 72); i = h + 1; } run(i, total, L.seg);
    }
  };
}
