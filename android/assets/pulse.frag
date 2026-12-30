#version 300 es
// BLD-Live, Pulse Chrome. Analytic liquid jets, normals, light rig and
// emissive point grid. No texture inputs or framebuffer feedback.
precision highp float;
out vec4 outColor;
uniform vec2 res;
uniform float time;
uniform vec4 sound;
uniform vec4 rays[11];
float sat(float v){return clamp(v,0.,1.);}
float sq(float v){return v*v;}
float bump(float x,float w){float v=x/w;return 1./(1.+v*v);}
mat2 rot(float a){float c=cos(a),s=sin(a);return mat2(c,s,-s,c);}
vec3 blend3(vec3 a,vec3 b,float k){
 float f=clamp(.5+.5*(b.x-a.x)/k,0.,1.);
 return mix(a,b,f)+vec3(k*f*(1.-f),0.,0.);
}
vec3 body(vec2 p){
 float r=length(p);
 vec3 h=vec3(.012-r*r,-2.*p);
 for(int i=0;i<11;++i){
  vec4 a=rays[i];
  float l=dot(p,a.xy);
  vec2 normal=vec2(-a.y,a.x);
  float q=dot(p,normal);
  float d=sqrt(l*l+.015);
  float s1=d-.015/d;
  float w=1.-s1*a.z;
  float inv=1./(1.+1.25*s1);
  float rr=a.w*w*inv;
  float v=rr*rr*sign(w)-q*q-sq(min(l,0.));
  float dv=-2.*abs(rr)*a.w*(a.z+1.25)*inv*inv*l/d*(1.+.015/(d*d))-2.*min(l,0.);
  vec3 b=vec3(v,dv*a.xy-2.*q*normal);
  h=blend3(h,b,.0089);
 }
 return h;
}
// The chrome reflects long porcelain strips, a violet rim and two narrow
// gold flags. Distance to the reflected strip controls specular falloff.
vec3 silver(vec3 r,float t,float u){
 float a=r.y+.12*r.x+.16*r.z+.07*sin(r.x*5.+t);
 float b=r.x-.24*r.y+.25*r.z;
 float c=r.z-.38*r.x+.32*r.y;
 float g=.013+.040*(.5+.5*sin(a*7.+.7))*smoothstep(-.4,.75,r.z);
 g+=.97*exp(-sq((a-.49)/.142))+.38*bump(a-.44,.043);
 g+=.83*bump(b+.56,.120)*smoothstep(-.98,.2,r.z);
 g+=.53*bump(a+.76,.102)+.66*bump(a+.6,.025);
 g+=.82*bump(b-.84,.032)+.63*bump(c+.27,.057);
 g+=.09*bump(b-.13,.2)*smoothstep(-.3,.6,a);
 g*=.38+.62*smoothstep(-.85,-.22,r.z);
 g+=.39*bump(r.z+.83,.032);
 vec3 m=mix(vec3(.64,.622,.81),vec3(.99,.97,1.11),smoothstep(.0,.9,g))*g;
 m+=vec3(.08,.02,.1)*bump(b+.42,.043);
 float l=bump(a+.39,.030)*smoothstep(-.3,.5,r.x)+bump(b+.87,.030)*(1.-smoothstep(-.55,.12,r.y))+bump(c+.63,.020)*.54;
 return mix(m,vec3(1.05,.926,.044),sat(l*1.47));
}
void main(){
 vec2 uv=gl_FragCoord.xy/res;
 // The camera is fixed to the right of a 16:9 composition. Tablet and
 // landscape widths only extend the distant left jet.
 float aspect=max(1.777778,res.x/res.y);
 float tail=max(0.,(1.-uv.x)*aspect-.87);
 float extra=aspect-1.777778;
 vec2 p=vec2((uv.x-1.)*aspect+.666667,uv.y-.631);
 p.x+=tail-tail/(1.+tail*(1./.907778-1./(.907778+extra)));
 float t=time;
 float low=sound.x,mid=sound.y,air=sound.z,hit=sound.w;
 vec2 v=vec2(p.x/1.28,p.y);
 // Bend the two long jets around the body. The visible grid and the
 // reflective outer wall share the same local coordinates.
 v.y+=.084*sq(max(0.,-p.x)/1.11)+.109*smoothstep(.17,.72,p.x);
 v.y+=(.014+.019*mid)*sin(6.*v.x+t*1.21)*smoothstep(.09,.55,abs(v.x));
 float radius=length(v);
 float turn=.018*sin(t*.71)+.022*low*sin(1.17*t);
 // The roots are pulled around the centre by a slow cross current.
 // Surface-normal derivatives below include this torsion.
 turn+=(.10+.042*sin(t*1.14)+.08*mid)*exp(-sq((radius-.22)/.205))*sin(8.*v.y+4.*v.x-.36*t);
 turn+=.024*cos(7.*v.x+2.6*v.y+t*.68);
 turn*=1.-.91*smoothstep(.35,.76,-v.x);
 
 v=rot(turn)*v;
 float crest=exp(-sq((v.x-.031)/.157)-sq(v.y/.286));
 v.y-=(.024+.036*low)*crest*cos(12.*v.x-t*.89);
 vec3 H=body(v);
 float h=H.x;
 vec2 grad=vec2(dot(H.yz,dFdx(v)),dot(H.yz,dFdy(v)))*res.y;
 float dh=max(.0000001,length(grad)/res.y);
 float aa=smoothstep(-.78*dh,.78*dh,h);
 float z=sqrt(max(h,.0));
 // Coarse reject outside the surface. All derivatives used by
 // geometry and the analytic silhouette have already been evaluated.
 if (h < -1.5*dh){outColor=vec4(0.,0.,0.,1.);return;}
 vec3 n=normalize(vec3(-grad,2.*z+.000001));
 vec3 r=reflect(vec3(0.,0.,-1.),n);
 r.xy=rot(.18+.21*sin(.48*t)+air*.07)*r.xy;
 r.yz=rot(.34+.21*cos(.82*t)+.12*mid)*r.yz;
 r.xz=rot(.27*sin(t*.52)+low*.10)*r.xz;
 vec3 color=silver(r,t*.68,uv.x);
 color+=vec3(.72,.76,.98)*pow(1.-n.z,3.)*.86;
 // The flowing display uses intrinsic coordinates of the long jets.
 // Its width follows the actual taper instead of cutting through the edges.
 vec4 guide = v.x<0. ? rays[6] : rays[0];
 float run=dot(guide.xy,v);
 float arm=abs(v.x);
 float s1=sq(run)*inversesqrt(sq(run)+.015);
 float reach=guide.w*max(.001,1.-s1*guide.z)/(1.+1.25*s1);
 float lip=(.012+.121*exp(-16.6*sq(arm))+.018*low*crest);
 float width=mix(lip,max(.001,reach*(.61+.077*mid)),smoothstep(.12,.51,arm));
 float y=v.y-v.x*guide.y/guide.x;
 float X=v.x*1.28+.026*n.x;
 float centre=(.269*cos(9.63*X-1.31*t-.32)+.121*sin(14.*X+.97*t+.2*mid)+.073*mid)*width;
 float yy=(y-centre)/width+.085*n.y;
 float roll=.62*sin(X*12.3+t+1.1*yy)+.27*yy*yy;
 // Guide a narrow glint along the contour on a bright transient.
 float ripple = sq(sq(.5+.5*cos(X*8.6-t*2.7+.46*yy)));
 vec2 coords=vec2(X*58.-t*.87+roll,yy*(6.55+.64*mid)+.94*sin(t+X*8.6)+.85*n.x);
 float d=length(fract(coords+.5)-.5);
 float br=1.-smoothstep(.73,1.24,abs(yy));
 float shift=sin(t*.88+yy*.32);
 vec3 hue=.505+.495*cos(vec3(2.42,.37,-1.2)+X*7.9+.68*shift+yy*.27);
 hue.b=1.;hue.r*=.66;hue.g*=.94;
 hue.rg*=vec2(1.-.81*smoothstep(.26,.65,-X),.52+.48*smoothstep(-.4,.05,X));
 float light=bump(yy-.72,.125);
 float delta=clamp((35.+2.38/width)/res.y,.042,.216);
 float pt=1.-smoothstep(.192-delta,.192+delta,d);
 float speck=bump(d,.25);
 // Conserve light once several grid rows fall in a single pixel.
 float density=smoothstep(.22,1.,4.8/(width*res.y));
 float pulse=sin(21.*X-3.1*t+.74*yy);
 float flare = .095+.72*air+.41*hit;
 float sparkle=sq(sq(sq(.5+.5*pulse)))*flare;
 float glow=mix(.012+.087*speck+pt*(1.38+.40*mid),.27,density);
 vec3 led=vec3(.004,.003,.027)+hue*(glow+1.44*light+.029*mid+sparkle*(.12+pt));
 led+=vec3(.65,.97,1.)*sq(light)*.39+(.41*light+.27*sparkle)*pt;
 color*=.93+(.19+.19*air+.23*hit)*ripple;
 color=mix(color,led,br*(1.-.096*smoothstep(.62,1.2,color.r)));
 color=mix(color,vec3(.57,.56,.67)+color*.22,.68*(1.-smoothstep(.05,1.8,h/dh)));
 outColor=vec4(color*aa,1.);
}
