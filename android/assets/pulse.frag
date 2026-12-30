#version 300 es
// BLD-Live, Pulse Chrome. Analytic liquid jets, normals, light rig and
// emissive point grid. No texture inputs or framebuffer feedback.
precision highp float;
out vec4 outColor;
uniform vec2 res;
uniform float time;
uniform vec4 sound;
// Opaque native surface. During an offline poster render a zero-alpha
// background requests straight RGBA with analytic coverage instead.
uniform vec4 backdrop;
uniform vec4 rays[11];
float sat(float v){return clamp(v,0.,1.);}
float sq(float v){return v*v;}
float bump(float x,float w){float v=x/w;return 1./(1.+v*v);}
mat2 rot(float a){float c=cos(a),s=sin(a);return mat2(c,s,-s,c);}
vec3 blend3(vec3 a,vec3 b,float k){
 // Cubic smooth union. The gradient also has a smooth derivative where
 // each jet meets the body, so the studio reflections have no hard elbows.
 float v=max(0.,1.-abs(a.x-b.x)/k);
 float weight=.5*v*v;
 vec3 pick=a.x>b.x?a:b;
 vec3 other=a.x>b.x?b:a;
 return vec3(pick.x+k*v*weight/3.,mix(pick.yz,other.yz,weight));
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
  h=blend3(h,b,.0133);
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
 g+=.94*exp(-sq((a-.49)/.166))+.45*bump(a-.44,.035);
 g+=.79*bump(b+.56,.109)*smoothstep(-.98,.2,r.z);
 g+=.44*bump(a+.76,.084)+.66*bump(a+.6,.022);
 g+=.71*bump(b-.84,.034)+.41*bump(c+.27,.037);
 g+=.09*bump(b-.13,.2)*smoothstep(-.3,.6,a);
 g*=.38+.62*smoothstep(-.85,-.22,r.z);
 g+=.28*bump(r.z+.83,.036);
 vec3 m=mix(vec3(.64,.622,.81),vec3(.99,.97,1.11),smoothstep(.0,.9,g))*g;
 m+=vec3(.08,.02,.1)*bump(b+.42,.043);
 float l=bump(a+.39,.030)*smoothstep(-.3,.5,r.x)+bump(b+.87,.030)*(1.-smoothstep(-.55,.12,r.y))+bump(c+.63,.020)*.54;
 m*=.76+.182*smoothstep(.27,.78,g);
 m+=vec3(.031,.042,.098)*bump(c-.15,.231);
 m+=vec3(.21,.17,.34)*bump(a+.129+.05*sin(6.*r.x),.035);
 m+=vec3(.23,.20,.38)*bump(c-.72,.035);
 m=(m+.08*sq(g))/(1.+.21*max(0.,g-.66));
 return mix(m,vec3(1.02,.92,.032),sat(l*1.19));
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
 // The fibre is anchored at the centre. Send pressure through the arms,
 // preserving the position of the bright crown over the name.
 float arm=abs(v.x);
 float lateral=smoothstep(.114,.51,arm);
 float left=1.-smoothstep(-.16,.16,v.x);
 float radius=length(v);
 float edge=smoothstep(.100,.42,radius);
 float timeCore=t*.238;
 float taper=1.-.94*smoothstep(.09,.33,abs(v.y));
 v.y+=(.078*sq(max(0.,-p.x)/1.11)+.109*smoothstep(.17,.72,p.x))*taper;
 float wave=sin(v.x*8.6-t*1.48+left*.89);
 v.y+=lateral*(.011*sin(t*.85+v.x*5.)+.046*wave*low+.025*hit*sin(10.*v.x-.92*t));
 float turn=.013*sin(timeCore)+.015*low*sin(1.17*t)*edge;
 turn+=(.139+.014*sin(timeCore)+.016*mid)*exp(-sq((radius-.22)/.205))*sin(8.*v.y+4.*v.x-.08*sin(timeCore));
 turn+=.014*cos(7.*v.x+2.6*v.y+t*.17);
 turn-=.026*sin(15.*v.x-7.*v.y+.16*sin(timeCore))*exp(-sq((radius-.25)/.15));
 turn*=1.-.96*smoothstep(.29,.64,-v.x);
 v=rot(turn)*v;
 float crest=exp(-sq((v.x-.031)/.157)-sq(v.y/.286));
 v.y-=(.003+.004*low)*crest*cos(12.*v.x-timeCore*.89);
 v.x+=edge*(.012*air+.016*hit)*sin(v.y*14.+t*.91);
 vec3 H=body(v);
 float h=H.x;
 vec2 grad=vec2(dot(H.yz,dFdx(v)),dot(H.yz,dFdy(v)))*res.y;
 float dh=max(.0000001,length(grad)/res.y);
 float aa=smoothstep(-.78*dh,.78*dh,h);
 float z=sqrt(max(h,.0));
 // Coarse reject outside the surface. All derivatives used by
 // geometry and the analytic silhouette have already been evaluated.
 if (h < -1.5*dh){outColor=backdrop;return;}
 vec3 n=normalize(vec3(-grad,2.*z+.000001));
 vec3 r=reflect(vec3(0.,0.,-1.),n);
 float flow=.18+.82*lateral;
 r.xy=rot(.193+flow*(.13*sin(.48*t)+air*.1+hit*.17))*r.xy;
 r.yz=rot(.40+flow*(.16*cos(.82*t)+.18*mid))*r.yz;
 r.xz=rot(.07+flow*(.26*sin(t*.52)+low*.20))*r.xz;
 vec3 color=silver(r,t*.28,uv.x);
 float foil=1.-smoothstep(.15,.43,arm);
 color*=1.169-.20*foil;
 float grazing=bump(r.z+.63+.17*r.x,.060);
 color+=vec3(.39,.38,.55)*grazing;
 color+=vec3(.82,.66,.008)*bump(r.x+.8*r.y+.315,.031)*smoothstep(.032,.19,radius)*.385;
 color+=vec3(.045,.018,.111)*exp(-sq((v.y+.157)/.038))*foil;
 color+=vec3(.72,.76,.98)*pow(1.-n.z,3.)*.72;
 // The flowing display uses intrinsic coordinates of the long jets.
 // Its width follows the actual taper instead of cutting through the edges.
 vec4 guide = v.x<0. ? rays[6] : rays[0];
 float run=dot(guide.xy,v);
 float s1=sq(run)*inversesqrt(sq(run)+.015);
 float reach=guide.w*max(.001,1.-s1*guide.z)/(1.+1.25*s1);
 float lip=.014+.119*exp(-17.3*sq(v.x))+.003*low*crest;
 float width=mix(lip,max(.001,reach*(.495+.10*mid)),smoothstep(.10,.51,arm));
 float y=v.y-v.x*guide.y/guide.x;
 float X=v.x*1.28+.021*n.x+.007*sin(8.*v.y+3.*v.x);
 float centre=(.291*sin(11.8*X+.036)+.023+.039*sin(13.*X-timeCore)
       +.18*lateral*wave*low+.025*mid)*width;
 float yy=(y-centre)/width+.043*n.y;
 float roll=.24*sin(X*12.3+timeCore+1.1*yy)+.61*yy*yy-.63*yy;
 // Wrap the rows around the bevel. Curved isophotes and dots share the
 // same ridge, with slow tangential flow through the stationary centre.
 float wrap=smoothstep(.03,.169,width);
 roll+=wrap*(3.41*yy+1.92*X-1.10)*yy;
 float stepX=66.+1.9*sin(yy*.7);
 vec2 coords=vec2(X*stepX-t*.263+roll+.19*yy,yy*7.95+.51*sin(timeCore+X*8.6)+.91*n.x+.55*n.y+wrap*.82*cos(X*8.6+yy*.61));
 float d=length(fract(coords+.5)-.5);
 float br=1.-smoothstep(.74,1.18,abs(yy));
 float shift=sin(timeCore+yy*.32+.17*low);
 vec3 hue=mix(vec3(.124,.15,.98),vec3(.005,.68,1.),smoothstep(-.39,-.07,X+.024*shift));
 hue=mix(hue,vec3(.29,.085,1.),smoothstep(-.063,.15,X-.061*yy+.037*shift));
 hue=mix(hue,vec3(.86,.114,1.),smoothstep(.117,.29,X-.042*yy+.024*shift));
 float light=bump(yy-.767,.083);
 float halo=bump(yy-.68,.257)*exp(-sq(X/.393));
 float secondary=bump(yy+1.,.139)*exp(-sq(X/.22));
 float delta=clamp((32.+2.18/width)/res.y,.042,.216);
 float dotRadius=.16+.014*air+(.007+.041*lateral)*hit;
 float pt=1.-smoothstep(dotRadius-delta,dotRadius+delta,d);
 float speck=bump(d,.191);
 float density=smoothstep(.16,.91,6.6/(width*res.y));
 float pulse=sin(21.*X-3.1*t+.74*yy);
 float flare = .043+.386*air+.4*hit;
 float sparkle=sq(sq(sq(.5+.5*pulse)))*flare;
 float glow=mix(.004+.057*speck+pt*1.25,.154,density);
 vec3 led=vec3(.001,.002,.013)+hue*(glow+1.31*light+.16*halo+.14*secondary+sparkle*(.009+.25*pt));
 led+=vec3(.5,.91,1.)*sq(light)*.38+.27*light*pt;
 float ripple=sq(sq(.5+.5*cos(16.5*arm-t*3.1+.64*clamp(yy,-1.2,1.2))));
 led+=hue*hit*lateral*ripple*(pt*.85+.28);
 color*=.97+(.08+.45*air+.58*hit)*ripple*lateral;
 color+=vec3(.21,.39,.86)*(air+.31*hit)*sq(ripple)*lateral;
 float line=bump(yy-.75,.18)*(1.-smoothstep(.1,.31,abs(X-.079)));
 led+=vec3(.03,.196,.24)*line;
 color=mix(color,led,br*(1.-.055*smoothstep(.62,1.2,color.r)));
 // One highlight near grazing incidence, followed by a dark
 // reflection. Integrate the tip over a pixel to keep subpixel rays solid.
 float along=h/dh;
 float soft=1.-smoothstep(.03,1.61,along);
 color=mix(color,vec3(.69,.66,.80)+color*.192,.86*soft);
 color=clamp(color,0.,1.);
 outColor=backdrop.a>.5?vec4(mix(backdrop.rgb,color,aa),1.):vec4(color,aa);
}
