// N5 mesh, lens and materials shared with Android 1.0.89. Dimensions in mm.
function setupN5(canvas) {
const gl=canvas.getContext("webgl2",{antialias:true,alpha:true,powerPreference:"low-power"});
if (!gl) throw Error("WebGL 2 不可用，请开启硬件加速");
const rad=x=>x*Math.PI/180, vertices=[],indices=[],ends=[], end=id=>ends[id]=indices.length;
function roundProfile(r){
    const result=[];
    let offset=0;
    for(let k=0;k<r.length;k+=5) {
        result.push(...r.slice(k,k+5));
        offset+=5;
        if(k+5==r.length) break;
        let da=r[k+9]-r[k+4],dy=r[k+5]-r[k],dr=r[k+6]-r[k+1];
        if(Math.abs(da)<6 || Math.abs(da)>46 || dy*dy+dr*dr<.42) continue;
        for(let j=1;j<=2;j++){
            let t=j/3;
            let bend=Math.tan(rad(da)*.25)*2*t*(1-t);
            result[offset++]=r[k]+t*dy-dr*bend;
            for(let c=1;c<=3;c++)
                result[offset++]=r[k+c]+t*(r[k+5+c]-r[k+c])+dy*bend;
            result[offset++]=r[k+4]+da*t;
        }
    }
    return result;
}
 function loft(material,x,z,...rings){
    let q=material<=4 || material>=7 ? 22 : 10;
    if(material==1 || material==8 || material==9) rings=roundProfile(rings);
    let n=4*(q+1);
    for(let k=0;k<rings.length;k+=5) {
        let base=vertices.length/7;
        let y=rings[k],w=rings[k+1],d=rings[k+2],r=rings[k+3];
        // The sample case has a 70 : 42.6 footprint. Increase the depth
        // at the rim, keeping the original width and a flat lid crown.
        if (material<=3 || material==7) {
            if(d>0) {d+=2.3; r+=2.3;}
            y*=y<0 ? 1.1 : 1.2;
        }
        let a=rad(rings[k+4]);
        let u=Math.cos(a),v=Math.sin(a);
        for(let i=0;i<n;i++) {
            let corner=Math.floor(i/(q+1));
            let t=(corner+(i%(q+1))/q)*Math.PI*.5;
            let c=Math.cos(t),s=Math.sin(t);
            let dx=(corner==0 || corner==3 ? 1:-1)*(w-r)+r*c;
            let dz=(corner<=1 ? 1:-1)*(d-r)+r*s;
            vertices.push(x+dx,y,z+dz,c*u,v,s*u,material);
            if(k==0) continue;
            let j=base+i,h=base+(i+1)%n;
            indices.push((j-n),j,h);
            indices.push((j-n),h,(h-n));
        }
    }
}
 // Revolve a hollow silicone skirt around the angled sound port. The return
// wall leaves a narrow dark gap between the lip and the nozzle.
function tip(side) {
    let first=vertices.length;
    loft(13,0,0,4,5.5,5.5,5.5,0,7.4,4.54,4.54,4.54,24,
            9.38,3.69,3.69,3.69,12,11.8,3.62,3.62,3.62,0,11.8,0,0,0,90);
    loft(9,0,0, 11,2.8,2.8,2.8,-135,9,3.6,3.6,3.6,-155,
        8.3,4.75,4.75,4.75,-152,7.4,5.27,5.27,5.27,-140,
        7.28,5.46,5.46,5.46,-90,7.41,5.63,5.63,5.63,-9,
        8.9,5.55,5.55,5.55,7,10.4,5.17,5.17,5.17,19,
        11.8,4.52,4.52,4.52,35,12.8,3.58,3.58,3.58,59,
        13.2,2.82,2.82,2.82,80,13.21,2.13,2.13,2.13,93,
        13,1.93,1.93,1.93,153,10.8,1.93,1.93,1.93,180);
    for(let i=first;i<vertices.length;i+=7) {
        for(let j=i;j<i+6;j+=3){
            let x=vertices[j],y=vertices[j+1],z=vertices[j+2];
            if(j==i && vertices[i+6]==9) y+=2.12;
            let a=.715*side*x+.699*y;
            vertices[j]=(-.699*x+.715*side*y);
            vertices[j+1]=(-.867*a+.498*z);
            vertices[j+2]=(.498*a+.867*z+(j==i?1.25:0));
        }
    }
}
 {
    // Matte capsule, polished seam, top insert and two recessed charging cups.
    loft(1,0,0, -21,0,0,0,-90, -21,23,7,6,-90, -20.7,26,10,9,-79,
        -19.9,29,13,12,-66, -18.5,31.4,15.4,14.4,-51,
        -16.6,33.3,17.3,16.3,-32, -14,34.4,18.4,17.4,-16,
        -11,34.85,18.85,17.85,-4, -7,35,19,18,0, -1.7,35,19,18,0,
        -1.55,34.9,18.9,17.9,55);
    loft(2,0,0, -1.55,34.9,18.9,17.9,-60,-1.36,35,19,18,0,
        -.24,35,19,18,0,0,34.8,18.8,17.8,70,0,33.85,17.85,16.85,90);
    loft(3,0,0, 0,33.86,17.86,16.86,90,0,0,0,0,90);
    for(const side of [-1,1]) {
        let x=side*16.2;
        loft(4,x,-4.1, 0,13.9,12.8,10.8,90,-.9,13.1,12,10,154,
                -6,11.8,9.7,8.7,166,-11,8,6,5,122,-12,0,0,0,90);
    }
    loft(5,0,13.6,0,15.7,3.35,3.3,90,-1,15.3,3,3,155,-2,0,0,0,90);
    // The USB receiver sits proud of the charging deck; its face is stippled.
    loft(6,0,13.6,-1.55,14.98,3.01,2.92,0,4.93,14.98,3.01,2.92,0,
            5.13,14.94,2.97,2.88,21,5.23,14.81,2.84,2.75,68,
            5.25,14.68,2.71,2.62,90,5.25,0,0,0,90);
    loft(5,0,-19.6, -.15,10.6,1.25,1.2,0,.38,10.6,1.25,1.2,0,
        .68,10.32,.94,.91,55,.69,0,0,0,90);
    end(0);
    // Hollow cap, inner lip and liner. All of these turn on the same rear axle.
    loft(1,0,0, .14,34.83,18.83,17.83,-65,.38,35,19,18,0,
            2,34.96,18.96,17.96,5,4.3,34.58,18.58,17.58,16,
            6.2,33.6,17.6,16.6,35,7.65,31.95,15.95,14.95,57,8.55,29.5,13.5,12.5,76,
            9,26,10,9,88,9.1,0,0,0,90);
    loft(2,0,0, .14,34.83,18.83,17.83,-75,.14,34.42,18.42,17.42,-90);
    loft(7,0,0,.14,34.42,18.42,17.42,-90,.14,31.5,15.5,14.5,-90,
            .4,31.1,15.1,14.1,-140, 3.8,30.2,14.2,13.2,-163,
            5.5,29.1,13.1,12.1,-130,6.2,27,11,10,-102,6.35,0,0,0,-90);
    end(1);
    for(const side of [-1,1]) {
        // QSG front silhouette 267 x 362. The 215-wide shell and 125-wide
        // touch strip stay coaxial, with the silicone tip on the outer side.
        loft(8,0,0,-7.8,0,0,0,-90,-7.1,4.2,4.2,4.2,-63,
            -5,7.1,7.1,7.1,-39,-2.7,8.35,8.35,8.35,-15,
            -.6,8.55,8.55,8.55,-3,.9,8.48,8.48,8.48,12,
            1.02,8.44,8.44,8.44,12,1.16,8.41,8.41,8.41,13,
            2.5,8.04,8.04,8.04,21,3.02,7.78,7.78,7.78,27,
            3.11,7.65,7.65,7.65,39,3.22,7.68,7.68,7.68,24,3.9,7.2,7.2,7.2,40,
            5.15,5.6,5.6,5.6,59,5.85,3.3,3.3,3.3,79,6,0,0,0,90);
        tip(side);
        loft(14,0,7.5, 1.6,0,0,0,-90,1.6,4.15,11.7,4.15,-90,1.98,4.72,12.21,4.72,-36,
             3.5,4.94,12.44,4.94,0,5.15,4.94,12.44,4.94,0,
             5.24,4.88,12.38,4.88,22,5.34,4.94,12.44,4.94,-19,6.6,4.94,12.44,4.94,0,7,4.88,12.38,4.88,35);
        loft(10,0,7.5,7,4.88,12.38,4.88,15,7.19,4.81,12.31,4.81,36,
            7.67,4.34,11.84,4.34,49,7.7,4.24,11.74,4.24,80);
        loft(11,0,7.5,7.7,4.25,11.75,4.25,80,7.73,3.98,11.48,3.98,86,
            7.85,0,0,0,90);
        loft(12,0,14.3,7.70,.86,3.04,.86,0,7.93,.81,2.99,.81,52,7.94,0,0,0,90);
        end(side<0 ? 2:3);
    }
    end(4);
}
const program=gl.createProgram();
function compile(type,source){
 const shader=gl.createShader(type);gl.shaderSource(shader,source);gl.compileShader(shader);
 if(!gl.getShaderParameter(shader,gl.COMPILE_STATUS))throw Error(gl.getShaderInfoLog(shader));
 gl.attachShader(program,shader);
}
compile(gl.VERTEX_SHADER,`#version 300 es
uniform mat4 model;
uniform vec3 lens;
in vec3 xyz,normal;
in float material;
out vec3 pos,N,V;
out float mat;
void main(){
    vec3 v=(model*vec4(xyz,1.)).xyz;
    N=mat3(model)*normal;
    V=vec3(0.,0.,310.)-v;
    mat=material;
    pos=xyz;
    float w=1.-v.z/310.;
    gl_Position=vec4(v.xy*lens.xy,-v.z*.006,w);
}
`);
compile(gl.FRAGMENT_SHADER,`#version 300 es
precision highp float;
out vec4 frag;
in vec3 pos,N,V;
in float mat;
uniform vec4 state; // lid, left, right, night
uniform vec2 part;  // part number, extraction progress
uniform sampler2D logo;
float sq(float x){return x*x;}
float capsule(vec2 p,vec2 size,float r){
    vec2 q=abs(p)-size+r;
    return length(max(q,0.))+min(max(q.x,q.y),0.)-r;
}
float ink(vec2 uv){
    return texture(logo,clamp(uv,0.,1.)*vec2(1.,.5)).a;
}
float lineDist(vec2 p,vec2 a,vec2 b){
    vec2 q=p-a,d=b-a;
    return length(q-d*clamp(dot(q,d)/dot(d,d),0.,1.));
}
float relief(vec2 u){
    if(u.x<0.)u=-u;
    float d=abs(u.y+.68*u.x)*.83;
    d=min(d,lineDist(u,vec2(-3.4,2.31),vec2(3.4,5.)));
    d=min(d,lineDist(u,vec2(3.4,-2.31),vec2(-3.4,-5.)));
    d=min(d,lineDist(u,vec2(3.4,5.),vec2(3.4,-2.31)));
    d=min(d,lineDist(u,vec2(4.7,4.35),vec2(4.7,-3.2)));
    d=min(d,lineDist(u,vec2(3.4,5.),vec2(4.7,4.35)));
    return d;
}
void main(){
    vec3 n=normalize(N),v=normalize(V),r=reflect(-v,n);
    vec3 p=pos;
    float nv=clamp(dot(n,v),0.,1.);
    float edge=sq(1.-nv)*(1.-nv);
    float key=max(dot(n,vec3(-.54,.73,.42)),0.);
    // Broadbox from camera left, overhead diffuser and a narrow right kicker.
    // Use different lobe widths for the pearl shell, chrome and rubber.
    float forwardLight=smoothstep(-.55,.35,r.z);
    float x=r.x-.11*r.y;
    float y=r.y+.13*r.x;
    float left=exp(-sq((x+.71)*4.1)-sq((r.y-.31)*1.6))*forwardLight;
    float top=exp(-sq((y-.81)*6.)-sq((x+.18)*1.25));
    float right=exp(-sq((x-.92)*10.)-sq((r.y-.28)*1.5))*smoothstep(-.77,-.1,r.z);
    float strip=left+.68*top+.68*right;
    float hair=exp(-sq((r.y-.96)*21.)-sq((r.x+.18)*2.))
              +exp(-sq((x+.88)*19.)-sq((y-.18)*1.4))*forwardLight
              +.7*exp(-sq((x-.945)*32.)-sq((r.y-.21)*1.8))*forwardLight;
    float rim=edge*(.17+.17*state.w)*(.41+.59*max(n.y,0.));
    float c=.067+.117*key+.19*strip+.035*n.y+rim;
    float ao=1.;
    float alpha=part.x<1.5?1.-smoothstep(.04,.82,part.y):1.;
    vec3 tint=vec3(.968,.985,1.025)+vec3(.043,.02,-.025)*left+vec3(-.053,.007,.055)*right;
    if(mat<1.5){
        float arch=exp(-sq((p.x+8.)*.038));
        c+=.02*arch+.045*exp(-sq((p.x-12.)*.086))*smoothstep(-18.,-4.,p.y);
        c*=1.-.27*exp(-sq((p.y+1.64)*2.1));
        c*=.83;
        c+=.23*hair+.098*top*arch;
        c+=.11*exp(-sq((r.y-.65)*14.)-sq((r.x+.4)*1.4))*forwardLight;
        if(part.x>.5 && p.y>8.4){
            vec2 uv=(p.xz+vec2(18.05,0.))/vec2(19.3,6.55)+.5;
            float label=ink(uv);
            c*=1.-.67*ink(uv+vec2(.006,.023));
            c=mix(c,.78+.18*strip,label);
        }
        if(part.x<.5 && p.z< -19.9){
            float port=capsule(p.xy-vec2(0.,-10.),vec2(4.66,1.74),1.74);
            c=mix(c,.02+.24*step(-.28,port),1.-smoothstep(-.05,.06,port));
            if(abs(p.x)<3.55 && abs(p.y+10.)<.33)c=.32;
        }
        if(part.x<.5 && p.z>21.05){
            float d=capsule(p.xy-vec2(0.,-5.6),vec2(3.31,.47),.47);
            c=mix(c,.17,1.-smoothstep(.01,.25,d));
            float on=smoothstep(0.,.19,state.x);
            vec3 led=vec3(.73,.88,1.);
            vec3 light=on*led*(.33*exp(-max(d,0.)*1.65)+.85*(1.-smoothstep(-.15,.04,d)));
            frag=vec4((tint*c+light)*alpha,alpha);return;
        }
    }else if(mat<2.5 || abs(mat-10.)<.5){
        float flags=smoothstep(.41,.51,abs(x+.14*y))*(1.-smoothstep(.83,.86,abs(x+.14*y)));
        c=.065+.25*key+.62*strip+.38*hair+.22*edge;
        if(mat>9.)c+=.182+.33*flags+.205*smoothstep(.62,.68,y);
        else c*=.42;
        if(part.x<.5 && p.z>21.05 && abs(p.x)<7. && p.y>-.85)c*=.25;
    }else if(mat<3.5){
        vec2 q=vec2(abs(p.x)-16.2,p.z+4.1);
        float d=capsule(q,vec2(13.9,12.8),10.8);
        float front=capsule(p.xz-vec2(0.,13.6),vec2(15.7,3.35),3.3);
        if(min(d,front)<0.)discard;
        c=.12+.102*key+.13*strip+.105*exp(-min(d,front)*3.);
        c*=.63+.37*smoothstep(-18.,-2.,p.z);
        float t=mix(state.y,state.z,smoothstep(-1.5,1.5,p.x));
        c*=1.-.59*exp(-max(0.,d)*.7)*(1.-smoothstep(0.,.24,t));
        vec2 u=vec2(abs(p.x)-28.8,p.z-6.6);
        float ring=length(u);
        if(ring<1.6) {
            vec2 uv=vec2(p.x<0.?-u.x:u.x,u.y)/2.9;
            float label=texture(logo,uv*vec2(.18,.22)+vec2(p.x<0.?.226:.742,.895)).a;
            c+=.24*max(label,1.-smoothstep(.01,.18,abs(ring-1.38)));
        }
    }else if(mat<4.5){
        c=(.076+.11*key+.16*strip)*clamp(.83+p.y*.065,.19,1.);
        c*=.55+.45*(p.x<0.?state.y:state.z);
    }else if(mat<5.5)c=.026+.031*key;
    else if(mat<6.5){
        c=.082+.062*key+.042*strip+.015*n.y;
        if(p.y>5.22){
            c+=.026*exp(-sq(p.x*.057));
            c+=.53*ink((p.xz-vec2(-5.65,13.6))/vec2(7.65,2.25)+.5);
            vec2 u=p.xz-vec2(4.,13.6);
            c+=.45*texture(logo,clamp(u/vec2(12.,2.3)+.5,0.,1.)*vec2(1.,.25)+vec2(0.,.5)).a;
        }else if(p.z>16.2 && abs(p.x)<11.3 && p.y>.24 && p.y<4.74){
            vec2 cell=fract(vec2(p.x*.87+.5,(p.y-.24)/.9))-.5;
            float d=length(cell);
            c*=.4+.6*smoothstep(.065,.18,d);
            c+=.193*(1.-smoothstep(.036,.17,length(cell-vec2(.035,-.115))));
        }
        c*=.58+.42*smoothstep(-.1,1.,p.y);
    }else if(mat<7.5){
        c=.092+.1*key+.13*strip+rim*.75+.104*(1.-smoothstep(-12.,12.,p.z));
        c*=.64+.36*smoothstep(.6,5.5,p.y);
        vec2 q=vec2(abs(p.x)-15.,p.z+1.);
        c*=1.-.54*exp(-dot(q,q)*.007)*(1.-smoothstep(0.,.48,mix(state.y,state.z,smoothstep(-5.,5.,p.x))));
        c+=.045*exp(-sq((p.x+11.)*.05));
        if(p.y>5.9){
            vec2 u=p.xz;
            if(abs(u.x)<5.2 && abs(u.y)<5.7){
                float line=relief(u);
                c+=.19*(1.-smoothstep(.12,.34,relief(u+vec2(-.16,.23))));
                c=mix(.034,c,smoothstep(.09,.24,line));
            }
        }
        c*=.65+.35*smoothstep(.0,4.,p.y);
    }else if(mat<8.5 || mat>13.5){
        float shell=mat<8.5?1.:0.;
        float occlusion=capsule(p.xz-vec2(0.,7.5),vec2(4.9,12.4),4.9);
        c=.077+.173*key+.21*strip+.095*hair+rim+.04*n.y;
        tint+=vec3(-.082,.015,.105)*smoothstep(.42,.98,r.y);
        if(shell>.5) {
            c*=.39+.61*smoothstep(-.18,2.65,occlusion+.94);
            c*=1.-.71*(1.-smoothstep(.04,.135,abs(p.y-3.12)));
            c*=1.-.44*(1.-smoothstep(.035,.107,abs(p.y+2.63)));
            // Wrap the two perforated areas around the barrel in millimetres.
            // Each recess has a shadowed bore and a small bevel facing the softbox.
            if(p.y<2.6 && p.y>-2.32) {
                float u=atan(p.z,max(.01,abs(p.x)))*8.28;
                vec2 vent=vec2(u-4.65,p.y-.18);
                bool rear=u<0.;
                if(rear) vent=vec2(u+6.8,p.y-.4);
                float row=floor(vent.y/.84+.5);
                float col=floor(vent.x/.91+.5-.5*mod(row,2.))+.5*mod(row,2.);
                if(abs(row)<=2. && abs(col)<=2. && (!rear || abs(row)<=1.) && abs(row)+abs(col)<=3.65) {
                    vec2 d=vent-vec2(col*.91,row*.84);
                    float radius=length(d);
                    c+=.195*(1.-smoothstep(.026,.088,abs(radius-.154)))*smoothstep(-.06,.11,-d.y);
                    c=mix(.019,c,smoothstep(.067,.152,radius));
                }
            }
        }
        if(shell<.5 && p.z>7.9 && p.y>2.1) {
            c*=1.-.78*(1.-smoothstep(.035,.12,abs(p.y-5.24)));
        }
        if(shell<.5 && abs(p.x)>4.48 && p.z>8. && p.z<17. && p.y>2.1 && p.y<5.1) {
            vec2 uv=vec2((p.z-12.52)*sign(p.x)/8.75,(p.y-3.88)/1.88)+.5;
            c+=.208*texture(logo,clamp(uv,0.,1.)*vec2(.82,.218)+vec2(.154,.52)).a;
        }
    }else if(mat<9.5){
        c=.104+.143*key+.032*strip+rim*.56+.02*n.y;
        c*=.32+.68*smoothstep(10.4,13.,length(p));
    }else if(mat>12.5)c=.048+.085*key+.124*strip;
    else if(mat>11.5){
        vec2 uv=vec2(p.x,p.z-14.3);
        float rad=capsule(uv,vec2(.81,2.99),.81);
        vec2 mesh=vec2(uv.x+uv.y,uv.x-uv.y)*2.65;
        float dotGrid=length(fract(mesh)-.5);
        c=mix(.12,.42+.19*key+.22*strip+.21*smoothstep(.08,.36,dotGrid),1.-smoothstep(-.14,-.01,rad));
    }else {
        float dir=part.x<2.5?1.:-1.;
        float sweep=.5+.5*dot(r,vec3(-.78,.45,.42));
        c=.122+.08*key+.094*strip+.065*sweep+.053*exp(-sq((p.x+2.)*.28));
        c+=.046*(1.-smoothstep(-3.,5.,p.z));
        c*=.43+.57*smoothstep(.0,.31,capsule(p.xz-vec2(0.,14.3),vec2(.84,3.02),.84));
        vec2 uv=vec2(-dir*(p.z-3.25)/10.65,dir*p.x/4.05)+.5;
        float mark=ink(uv);
        c*=1.-.53*ink(uv+vec2(.006,.017));
        c=mix(c,.8+.09*sweep+.084*cos(p.z*.58+r.y*3.5)+.07*strip,mark);
    }
    if(part.x<.5 && mat>2.5)ao*=.4+.6*smoothstep(.05,.75,state.x);
    if(part.x>1.5){
        ao*=mix(.46+.54*smoothstep(-1.,7.,p.y),1.,smoothstep(0.,.4,part.y));
        ao*=.33+.67*smoothstep(0.,.48,max(state.x,part.y));
        if(mat<10.)c+=part.y*(.022+.044*key+.085*edge);
    }
    float grain=fract(52.982*fract(dot(gl_FragCoord.xy,vec2(.06711,.005838))))-.5;
    frag=vec4(alpha*tint*(c*ao+(mat<1.5?.032:(mat>7.5?.079:.024))*grain),alpha);
}
`);
["xyz","normal","material"].forEach((n,i)=>gl.bindAttribLocation(program,i,n));
gl.linkProgram(program);
if(!gl.getProgramParameter(program,gl.LINK_STATUS))throw Error(gl.getProgramInfoLog(program));
gl.useProgram(program); gl.enable(gl.DEPTH_TEST); gl.depthFunc(gl.LEQUAL);
function buffer(type,data){gl.bindBuffer(type,gl.createBuffer());gl.bufferData(type,data,gl.STATIC_DRAW)}
buffer(gl.ARRAY_BUFFER,new Float32Array(vertices));buffer(gl.ELEMENT_ARRAY_BUFFER,new Uint16Array(indices));
for(let i=0;i<3;i++){
 gl.enableVertexAttribArray(i);gl.vertexAttribPointer(i,i===2?1:3,gl.FLOAT,false,28,i*12);
}
const ink=document.createElement("canvas");ink.width=768;ink.height=512;
const ctx=ink.getContext('2d');ctx.scale(2,2);ctx.fillStyle='#fff';
ctx.moveTo(10,117);
ctx.lineTo(56,10);
ctx.lineTo(91,10);
ctx.lineTo(135,117);
ctx.lineTo(100,117);
ctx.lineTo(92,97);
ctx.lineTo(51,97);
ctx.lineTo(44,117);
ctx.closePath();
ctx.moveTo(60,74);
ctx.lineTo(72,42);
ctx.lineTo(84,74);
ctx.closePath();
ctx.moveTo(142,117);
ctx.lineTo(142,10);
ctx.lineTo(172,10);
ctx.lineTo(172,53);
ctx.lineTo(214,10);
ctx.lineTo(255,10);
ctx.lineTo(201,61);
ctx.lineTo(257,117);
ctx.lineTo(213,117);
ctx.lineTo(172,74);
ctx.lineTo(172,117);
ctx.closePath();
ctx.moveTo(369,14);
ctx.bezierCurveTo(335,6,258,-2,258,64);
ctx.bezierCurveTo(258,126,332,125,373,113);
ctx.lineTo(373,52);
ctx.lineTo(317,52);
ctx.lineTo(317,76);
ctx.lineTo(342,76);
ctx.lineTo(342,93);
ctx.bezierCurveTo(315,98,291,95,291,64);
ctx.bezierCurveTo(291,33,326,28,369,39);
ctx.closePath();
ctx.fill('evenodd');ctx.font='bold 48px Arial';ctx.fillText('│ N SERIES',16,181,346);
ctx.font='bold 54px Arial';ctx.fillText('L',72,247);ctx.fillText('R',266,247);
gl.bindTexture(gl.TEXTURE_2D,gl.createTexture());gl.texImage2D(gl.TEXTURE_2D,0,gl.RGBA,gl.RGBA,gl.UNSIGNED_BYTE,ink);
gl.generateMipmap(gl.TEXTURE_2D);
for(let edge of [gl.TEXTURE_WRAP_S,gl.TEXTURE_WRAP_T])gl.texParameteri(gl.TEXTURE_2D,edge,gl.CLAMP_TO_EDGE);
const [matrix,lens,state,part]=['model','lens','state','part'].map(n=>gl.getUniformLocation(program,n));
function render(m,id,t){
 const start=id===0?0:ends[id-1];gl.uniformMatrix4fv(matrix,false,m.toFloat32Array());
 gl.uniform2f(part,id,t);gl.drawElements(gl.TRIANGLES,ends[id]-start,gl.UNSIGNED_SHORT,start*2);
}
function draw(open,left,right,hidden,yaw,pitch){
 const w=canvas.width,h=canvas.height;
 gl.viewport(0,0,w,h);gl.clear(gl.COLOR_BUFFER_BIT|gl.DEPTH_BUFFER_BIT);
 gl.uniform4f(state,open,left,right,0);
 const out=Math.max(left,right),o=Math.max(open,out),height=Math.max(61+31*o+7*out,(87+37*out)*h/w);
 gl.uniform3f(lens,2*h/(height*w),2/height,0);
 const view=new DOMMatrix().translate(0,6-14*o-6*out,0).rotateAxisAngle(1,0,0,12+21*o-16*out+pitch)
    .rotateAxisAngle(0,1,0,3+11*o-14*out+yaw);
 if(hidden<.82){
   const m=view.translate(0,-31*hidden,-55*hidden).scale3d(1-.32*hidden);
   render(m,0,hidden); render(m.translate(0,0,-19.85).rotateAxisAngle(1,0,0,-106*open).translate(0,0,19.85),1,hidden);
 }
 function ear(side,t){
   const f=t*(.55+.45*t*(3-2*t)),arc=Math.sin(Math.PI*t),turn=t*(.6+.4*t*(3-2*t));
   const m=view.translate(side*(14.15+25.8*f+4.3*arc),-2.6+54.5*t+3*arc,-6.1+20*f+6*arc)
     .rotateAxisAngle(0,1,0,side*(32-42*turn-9*arc)).rotateAxisAngle(1,0,0,69*turn)
     .rotateAxisAngle(0,1,0,side*(14*turn+6*arc-25*hidden)).rotateAxisAngle(0,0,1,side*19*arc);
   if(hidden>0){
     m.m41+=((side<0?-23.9:20.3)-m.m41)*hidden;
     m.m42+=((side<0?-1.5:23.4)-m.m42)*hidden;
     m.rotateAxisAngleSelf(0,0,1,side*28*hidden).scale3dSelf(1+.71*hidden);
   }
   render(m,side<0?2:3,t);
 }
 ear(-1,left);ear(1,right);
}
// A single scene owns all transitions. Retarget from the displayed pose.
const smooth=t=>t*t*(3-2*t);
let pose=[0,0,0,0],goal=[],start=0,from,queue=[],duration,yaw=0,pitch=0,tx=0,ty=0,raf=0,drag,finish;
function tick(now){
 raf=0;
 if(!start&&queue.length){[duration,...goal]=queue.shift();start=now;from=pose}
 if(start){
   const t=Math.min(1,(now-start)/duration);pose=from.map((x,i)=>x+(goal[i]-x)*smooth(t));if(t===1)start=0;
 }
 yaw+=(tx-yaw)*.16;pitch+=(ty-pitch)*.16;
 if(canvas.width&&canvas.height)draw(...pose,yaw,pitch);
 canvas.parentElement.style.setProperty('--shadow',1-pose[3]);
 if(start||queue.length||Math.abs(tx-yaw)+Math.abs(ty-pitch)>.02)request();
 else if(finish){const fn=finish;finish=null;fn()}
}
function request(){if(!raf)raf=requestAnimationFrame(tick)}
function play(steps,done){queue=steps;start=0;finish=done;request()}
function size(){
 const d=Math.min(2,1800/canvas.clientWidth,1024/canvas.clientHeight),w=Math.round(canvas.clientWidth*d),h=Math.round(canvas.clientHeight*d);
 if(!w||!h)return;
 if(canvas.width!==w||canvas.height!==h){canvas.width=w;canvas.height=h}
 request()
}
new ResizeObserver(size).observe(canvas);
canvas.onpointerdown=e=>{drag=[e.clientX,e.clientY];canvas.setPointerCapture(e.pointerId)};
canvas.onpointermove=e=>{if(drag){tx=Math.max(-58,Math.min(58,(e.clientX-drag[0])*.48));ty=Math.max(-14,Math.min(18,(e.clientY-drag[1])*.23));request()}};
canvas.onlostpointercapture=()=>{drag=null;tx=ty=0;request()};
canvas.onwebglcontextrestored=()=>location.reload();
size();
const open=[820,1,0,0,0],lift=[850,1,1,1,0],fold=[620,0,1,1,0],hide=[660,0,1,1,1];
let lastKey='';
return {
 resetToClosed(){lastKey='';pose=[0,0,0,0];queue=[];start=0;finish=null;tx=ty=yaw=pitch=0;request()},
 replay(pair=true,mask=0){lastKey='';play([...(pose[3]>0?[[470,0,1,1,0],[490,1,1,1,0]]:[]),
   ...(pose[1]+pose[2]>0?[[650,1,0,0,0]]:[]),[430,0,0,0,0],open,...(pair?[lift,fold,hide]:mask===3?[]:[[760,1,mask&1?0:1,mask&2?0:1,0]])])},
 show(mask,worn){
   const key=mask+':'+(worn?1:0);
   if(key===lastKey)return;
   // If the case is already tucked away with both buds out, don't pop the lid
   // back open merely because worn confidence momentarily dropped while mask===0.
   if(mask===0&&!worn&&(pose[3]>0.5||lastKey==='0:1'))return;
   lastKey=key;
   const a=[],l=mask&1?0:1,r=mask&2?0:1;
   if(pose[3]>0)a.push([440,0,1,1,0]);
   if(pose[0]<1)a.push([700,1,pose[1],pose[2],0]);
   if(pose[1]!==l||pose[2]!==r)a.push([760,1,l,r,0]);
   if(worn&&!mask)a.push(fold,hide);
   if(a.length)play(a);
 },
 close(done){lastKey='closed';play([...(pose[3]>0?[[480,0,1,1,0],[450,1,1,1,0]]:[]),...(pose[1]+pose[2]>0?[[560,1,0,0,0]]:[]),[520,0,0,0,0]],done)},
 size
}
}
