package local.n5panel;

import android.content.Context;
import android.graphics.*;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.opengl.GLUtils;
import android.opengl.GLES30;
import android.opengl.Matrix;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Log;
import android.view.SurfaceView;
import android.view.SurfaceHolder;
import android.view.Surface;
import java.nio.*;
import static android.opengl.GLES20.*;

/** Small, on-demand product renderer. Coordinates in mm, Y up, +Z toward the front latch. */
final class N5CaseScene extends SurfaceView implements SurfaceHolder.Callback {
    private static final String TAG="N5Case";
    private final boolean night;
    private Engine engine;
    private float angle, left, right, hidden;
    private final Runnable ready, failed;

    N5CaseScene(Context ctx, boolean night, Runnable ready, Runnable failed) {
        super(ctx);
        this.night=night;
        this.ready=ready;
        this.failed=failed;
        setZOrderOnTop(true);
        getHolder().setFormat(PixelFormat.TRANSLUCENT);
        setForceDarkAllowed(false);
        getHolder().addCallback(this);
    }

    void pose(float angle, float left, float right, float hidden) {
        this.angle=angle; this.left=left; this.right=right; this.hidden=hidden;
        if (engine!=null) engine.frame(getWidth(),getHeight(),angle,left,right,hidden);
    }

    private float rate;
    void requestRate(float hz) {
        rate=hz;
        Surface s=getHolder().getSurface();
        if(s!=null && s.isValid()) {
            try { s.setFrameRate(hz,Surface.FRAME_RATE_COMPATIBILITY_DEFAULT); }
            catch(RuntimeException e) {Log.w(TAG,"Frame rate hint unavailable",e);}
        }
    }
    @Override public void surfaceCreated(SurfaceHolder holder) {
        Engine next=new Engine();
        engine=next;
        requestRate(rate);
        next.start(holder.getSurface());
    }
    @Override public void surfaceChanged(SurfaceHolder holder,int format,int w,int h) {
        if(engine!=null) engine.frame(w,h,angle,left,right,hidden);
    }
    @Override public void surfaceDestroyed(SurfaceHolder holder) {
        Engine old=engine;
        engine=null;
        if(old!=null) old.release();
    }

    private final class Engine implements Runnable {
        private final HandlerThread thread=new HandlerThread("N5 product preview");
        private Handler queue;
        private EGLDisplay display=EGL14.EGL_NO_DISPLAY;
        private EGLSurface window=EGL14.EGL_NO_SURFACE;
        private EGLContext context=EGL14.EGL_NO_CONTEXT;
        private Model model;
        private volatile boolean stopped;
        private final Object surfaceLock=new Object();
        private boolean queued,first=true;
        private int width,height;
        private float lid,l,r,hide;

        void start(Surface s) {
            thread.start();
            queue=new Handler(thread.getLooper());
            queue.post(() -> {
                try {
                    if (stopped) return;
                    display=EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
                    if (!EGL14.eglInitialize(display,null,0,null,0)) throw new IllegalStateException("EGL init");
                    int end=EGL14.EGL_NONE;
                    EGLConfig[] configs=new EGLConfig[1];
                    int[] count=new int[1];
                    {
                        int[] attrs={EGL14.EGL_RENDERABLE_TYPE,EGL14.EGL_OPENGL_ES2_BIT,
                            EGL14.EGL_SURFACE_TYPE,EGL14.EGL_WINDOW_BIT,
                            EGL14.EGL_RED_SIZE,8,EGL14.EGL_GREEN_SIZE,8,EGL14.EGL_BLUE_SIZE,8,
                            EGL14.EGL_ALPHA_SIZE,8,EGL14.EGL_DEPTH_SIZE,16,EGL14.EGL_SAMPLE_BUFFERS,0,end};
                        EGL14.eglChooseConfig(display,attrs,0,configs,0,1,count,0);
                    }
                    if (configs[0]==null) throw new IllegalStateException("EGL config");
                    context=EGL14.eglCreateContext(display,configs[0],EGL14.EGL_NO_CONTEXT,
                            new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION,3,end},0);
                    if(context==EGL14.EGL_NO_CONTEXT) context=EGL14.eglCreateContext(display,configs[0],EGL14.EGL_NO_CONTEXT,
                            new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION,2,end},0);
                    synchronized(surfaceLock) {
                        if(stopped) return;
                        window=EGL14.eglCreateWindowSurface(display,configs[0],s,new int[]{end},0);
                    }
                    if (!EGL14.eglMakeCurrent(display,window,window,context)) throw new IllegalStateException("EGL bind");
                    model=new Model(night);
                } catch (RuntimeException e) { error(e); }
            });
        }
        private void error(RuntimeException e) {
            model=null;
            Log.w(TAG,"Renderer unavailable",e);
            post(() -> { if (engine==this) failed.run(); });
        }
        synchronized void frame(int w,int h,float o,float a,float b,float hidden) {
            width=w; height=h; lid=o; l=a; r=b; hide=hidden;
            if (!queued && !stopped) { queued=true; queue.post(this); }
        }
        public void run() {
            int w,h; float o,a,b,k;
            synchronized (this) { queued=false; w=width; h=height; o=lid; a=l; b=r; k=hide; }
            if (stopped || model==null || w<1 || h<1) return;
            try {
                model.draw(w,h,o,a,b,k);
                synchronized(surfaceLock) {
                    if(stopped) return;
                    if (!EGL14.eglSwapBuffers(display,window)) throw new IllegalStateException("EGL swap");
                }
                if (first) {
                    first=false;
                    post(() -> { if (engine==this) ready.run(); });
                }
            } catch (RuntimeException e) { if (!stopped) error(e); }
        }
        void release() {
            synchronized(surfaceLock) {stopped=true;}
            queue.post(() -> {
                if (display!=EGL14.EGL_NO_DISPLAY) {
                    EGL14.eglMakeCurrent(display,EGL14.EGL_NO_SURFACE,EGL14.EGL_NO_SURFACE,EGL14.EGL_NO_CONTEXT);
                    if(window!=EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display,window);
                    if(context!=EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display,context);
                    EGL14.eglTerminate(display);
                    EGL14.eglReleaseThread();
                }
                // SurfaceHolder owns the native surface.
                thread.quitSafely();
            });
        }
    }

    // Cross sections are rounded rectangles. Each ring records height, half spans,
    // corner radius and the angle of its surface normal above horizontal.
    private static final class Mesh {
        private final FloatBuffer vertices=ByteBuffer.allocateDirect(1024*1024).order(ByteOrder.nativeOrder()).asFloatBuffer();
        private final ShortBuffer indices=ByteBuffer.allocateDirect(384*1024).order(ByteOrder.nativeOrder()).asShortBuffer();
        final int[] ends=new int[5];
        void end(int part) { ends[part]=indices.position(); }

        // Subdivide the curved meridian as well as the circumference. Interpolate
        // circular arcs from their end normals, keeping flat faces and seams exact.
        private static float[] roundProfile(float[] r) {
            float[] result=new float[r.length*3];
            int offset=0;
            for(int k=0;k<r.length;k+=5) {
                System.arraycopy(r,k,result,offset,5);
                offset+=5;
                if(k+5==r.length) break;
                float da=r[k+9]-r[k+4],dy=r[k+5]-r[k],dr=r[k+6]-r[k+1];
                if(Math.abs(da)<6 || Math.abs(da)>46 || dy*dy+dr*dr<.42f) continue;
                for(int j=1;j<=2;j++){
                    float t=j/3f;
                    float bend=(float)Math.tan(Math.toRadians(da)*.25)*2*t*(1-t);
                    result[offset++]=r[k]+t*dy-dr*bend;
                    for(int c=1;c<=3;c++)
                        result[offset++]=r[k+c]+t*(r[k+5+c]-r[k+c])+dy*bend;
                    result[offset++]=r[k+4]+da*t;
                }
            }
            return java.util.Arrays.copyOf(result,offset);
        }

        void loft(int material,float x,float z,float... rings) {
            int q=material<=4 || material>=7 ? 22 : 10;
            if(material==1 || material==8 || material==9) rings=roundProfile(rings);
            int n=4*(q+1);
            for(int k=0;k<rings.length;k+=5) {
                int base=vertices.position()/7;
                float y=rings[k],w=rings[k+1],d=rings[k+2],r=rings[k+3];
                // The sample case has a 70 : 42.6 footprint. Increase the depth
                // at the rim, keeping the original width and a flat lid crown.
                if (material<=3 || material==7) {
                    if(d>0) {d+=2.3f; r+=2.3f;}
                    y*=y<0 ? 1.1f : 1.2f;
                }
                double a=Math.toRadians(rings[k+4]);
                float u=(float)Math.cos(a),v=(float)Math.sin(a);
                for(int i=0;i<n;i++) {
                    int corner=i/(q+1);
                    double t=(corner+(i%(q+1))/(double)q)*Math.PI*.5;
                    float c=(float)Math.cos(t),s=(float)Math.sin(t);
                    float dx=(corner==0 || corner==3 ? 1:-1)*(w-r)+r*c;
                    float dz=(corner<=1 ? 1:-1)*(d-r)+r*s;
                    vertices.put(x+dx).put(y).put(z+dz).put(c*u).put(v).put(s*u).put(material);
                    if(k==0) continue;
                    int j=base+i,h=base+(i+1)%n;
                    indices.put((short)(j-n)).put((short)j).put((short)h);
                    indices.put((short)(j-n)).put((short)h).put((short)(h-n));
                }
            }
        }

        // Revolve a hollow silicone skirt around the angled sound port. The return
        // wall leaves a narrow dark gap between the lip and the nozzle.
        void tip(int side) {
            int first=vertices.position();
            loft(13,0,0,4,5.5f,5.5f,5.5f,0,7.4f,4.54f,4.54f,4.54f,24,
                    9.38f,3.69f,3.69f,3.69f,12,11.8f,3.62f,3.62f,3.62f,0,11.8f,0,0,0,90);
            loft(9,0,0, 11,2.8f,2.8f,2.8f,-135,9,3.6f,3.6f,3.6f,-155,
                8.3f,4.75f,4.75f,4.75f,-152,7.4f,5.27f,5.27f,5.27f,-140,
                7.28f,5.46f,5.46f,5.46f,-90,7.41f,5.63f,5.63f,5.63f,-9,
                8.9f,5.55f,5.55f,5.55f,7,10.4f,5.17f,5.17f,5.17f,19,
                11.8f,4.52f,4.52f,4.52f,35,12.8f,3.58f,3.58f,3.58f,59,
                13.2f,2.82f,2.82f,2.82f,80,13.21f,2.13f,2.13f,2.13f,93,
                13,1.93f,1.93f,1.93f,153,10.8f,1.93f,1.93f,1.93f,180);
            for(int i=first;i<vertices.position();i+=7) {
                for(int j=i;j<i+6;j+=3){
                    float x=vertices.get(j),y=vertices.get(j+1),z=vertices.get(j+2);
                    if(j==i && vertices.get(i+6)==9) y+=2.12f;
                    float a=.715f*side*x+.699f*y;
                    vertices.put(j,-.699f*x+.715f*side*y);
                    vertices.put(j+1,-.867f*a+.498f*z);
                    vertices.put(j+2,.498f*a+.867f*z+(j==i?1.25f:0));
                }
            }
        }

        Mesh() {
            // Matte capsule, polished seam, top insert and two recessed charging cups.
            loft(1,0,0, -21,0,0,0,-90, -21,23,7,6,-90, -20.7f,26,10,9,-79,
                -19.9f,29,13,12,-66, -18.5f,31.4f,15.4f,14.4f,-51,
                -16.6f,33.3f,17.3f,16.3f,-32, -14,34.4f,18.4f,17.4f,-16,
                -11,34.85f,18.85f,17.85f,-4, -7,35,19,18,0, -1.7f,35,19,18,0,
                -1.55f,34.9f,18.9f,17.9f,55);
            loft(2,0,0, -1.55f,34.9f,18.9f,17.9f,-60,-1.36f,35,19,18,0,
                -.24f,35,19,18,0,0,34.8f,18.8f,17.8f,70,0,33.85f,17.85f,16.85f,90);
            loft(3,0,0, 0,33.86f,17.86f,16.86f,90,0,0,0,0,90);
            for(int side:new int[]{-1,1}) {
                float x=side*16.2f;
                loft(4,x,-4.1f, 0,13.9f,12.8f,10.8f,90,-.9f,13.1f,12,10,154,
                        -6,11.8f,9.7f,8.7f,166,-11,8,6,5,122,-12,0,0,0,90);
            }
            loft(5,0,13.6f,0,15.7f,3.35f,3.3f,90,-1,15.3f,3,3,155,-2,0,0,0,90);
            // The USB receiver sits proud of the charging deck; its face is stippled.
            loft(6,0,13.6f,-1.55f,14.98f,3.01f,2.92f,0,4.93f,14.98f,3.01f,2.92f,0,
                    5.13f,14.94f,2.97f,2.88f,21,5.23f,14.81f,2.84f,2.75f,68,
                    5.25f,14.68f,2.71f,2.62f,90,5.25f,0,0,0,90);
            loft(5,0,-19.6f, -.15f,10.6f,1.25f,1.2f,0,.38f,10.6f,1.25f,1.2f,0,
                .68f,10.32f,.94f,.91f,55,.69f,0,0,0,90);
            end(0);
            // Hollow cap, inner lip and liner. All of these turn on the same rear axle.
            loft(1,0,0, .14f,34.83f,18.83f,17.83f,-65,.38f,35,19,18,0,
                    2,34.96f,18.96f,17.96f,5,4.3f,34.58f,18.58f,17.58f,16,
                    6.2f,33.6f,17.6f,16.6f,35,7.65f,31.95f,15.95f,14.95f,57,8.55f,29.5f,13.5f,12.5f,76,
                    9,26,10,9,88,9.1f,0,0,0,90);
            loft(2,0,0, .14f,34.83f,18.83f,17.83f,-75,.14f,34.42f,18.42f,17.42f,-90);
            loft(7,0,0,.14f,34.42f,18.42f,17.42f,-90,.14f,31.5f,15.5f,14.5f,-90,
                    .4f,31.1f,15.1f,14.1f,-140, 3.8f,30.2f,14.2f,13.2f,-163,
                    5.5f,29.1f,13.1f,12.1f,-130,6.2f,27,11,10,-102,6.35f,0,0,0,-90);
            end(1);
            for(int side:new int[]{-1,1}) {
                // QSG front silhouette 267 x 362. The 215-wide shell and 125-wide
                // touch strip stay coaxial, with the silicone tip on the outer side.
                loft(8,0,0,-7.8f,0,0,0,-90,-7.1f,4.2f,4.2f,4.2f,-63,
                    -5,7.1f,7.1f,7.1f,-39,-2.7f,8.35f,8.35f,8.35f,-15,
                    -.6f,8.55f,8.55f,8.55f,-3,.9f,8.48f,8.48f,8.48f,12,
                    1.02f,8.44f,8.44f,8.44f,12,1.16f,8.41f,8.41f,8.41f,13,
                    2.5f,8.04f,8.04f,8.04f,21,3.02f,7.78f,7.78f,7.78f,27,
                    3.11f,7.65f,7.65f,7.65f,39,3.22f,7.68f,7.68f,7.68f,24,3.9f,7.2f,7.2f,7.2f,40,
                    5.15f,5.6f,5.6f,5.6f,59,5.85f,3.3f,3.3f,3.3f,79,6,0,0,0,90);
                tip(side);
                loft(14,0,7.5f, 1.6f,0,0,0,-90,1.6f,4.15f,11.7f,4.15f,-90,1.98f,4.72f,12.21f,4.72f,-36,
                     3.5f,4.94f,12.44f,4.94f,0,5.15f,4.94f,12.44f,4.94f,0,
                     5.24f,4.88f,12.38f,4.88f,22,5.34f,4.94f,12.44f,4.94f,-19,6.6f,4.94f,12.44f,4.94f,0,7,4.88f,12.38f,4.88f,35);
                loft(10,0,7.5f,7,4.88f,12.38f,4.88f,15,7.19f,4.81f,12.31f,4.81f,36,
                    7.67f,4.34f,11.84f,4.34f,49,7.7f,4.24f,11.74f,4.24f,80);
                loft(11,0,7.5f,7.7f,4.25f,11.75f,4.25f,80,7.73f,3.98f,11.48f,3.98f,86,
                    7.85f,0,0,0,90);
                loft(12,0,14.3f,7.70f,.86f,3.04f,.86f,0,7.93f,.81f,2.99f,.81f,52,7.94f,0,0,0,90);
                end(side<0 ? 2:3);
            }
            end(4);
        }
        void upload() {
            int[] ids=new int[2];
            glGenBuffers(2,ids,0);
            glBindBuffer(GL_ARRAY_BUFFER,ids[0]);
            glBufferData(GL_ARRAY_BUFFER,vertices.position()*4,vertices.flip(),GL_STATIC_DRAW);
            glBindBuffer(GL_ELEMENT_ARRAY_BUFFER,ids[1]);
            glBufferData(GL_ELEMENT_ARRAY_BUFFER,indices.position()*2,indices.flip(),GL_STATIC_DRAW);
            for(int i=0;i<3;i++){
                glEnableVertexAttribArray(i);
                glVertexAttribPointer(i,i==2?1:3,GL_FLOAT,false,28,i*12);
            }
        }
    }
    private static final String VERT=
            "uniform mat4 model;\n"
            + "uniform vec3 lens;\n"
            + "attribute vec3 xyz,normal;\n"
            + "attribute float material;\n"
            + "varying vec3 pos,N,V;\n"
            + "varying float mat;\n"
            + "void main(){\n"
            + "    vec3 v=(model*vec4(xyz,1.)).xyz;\n"
            + "    N=mat3(model)*normal;\n"
            + "    V=vec3(0.,0.,310.)-v;\n"
            + "    mat=material;\n"
            + "    pos=xyz;\n"
            + "    float w=1.-v.z/310.;\n"
            + "    gl_Position=vec4(v.xy*lens.xy,-v.z*.006,w);\n"
            + "}\n";
    private static final String FRAG=
            "precision highp float;\n"
            + "varying vec3 pos,N,V;\n"
            + "varying float mat;\n"
            + "uniform vec4 state; // lid, left, right, night\n"
            + "uniform vec2 part;  // part number, extraction progress\n"
            + "uniform sampler2D logo;\n"
            + "float sq(float x){return x*x;}\n"
            + "float capsule(vec2 p,vec2 size,float r){\n"
            + "    vec2 q=abs(p)-size+r;\n"
            + "    return length(max(q,0.))+min(max(q.x,q.y),0.)-r;\n"
            + "}\n"
            + "float ink(vec2 uv){\n"
            + "    return texture2D(logo,clamp(uv,0.,1.)*vec2(1.,.5)).a;\n"
            + "}\n"
            + "float lineDist(vec2 p,vec2 a,vec2 b){\n"
            + "    vec2 q=p-a,d=b-a;\n"
            + "    return length(q-d*clamp(dot(q,d)/dot(d,d),0.,1.));\n"
            + "}\n"
            + "float relief(vec2 u){\n"
            + "    if(u.x<0.)u=-u;\n"
            + "    float d=abs(u.y+.68*u.x)*.83;\n"
            + "    d=min(d,lineDist(u,vec2(-3.4,2.31),vec2(3.4,5.)));\n"
            + "    d=min(d,lineDist(u,vec2(3.4,-2.31),vec2(-3.4,-5.)));\n"
            + "    d=min(d,lineDist(u,vec2(3.4,5.),vec2(3.4,-2.31)));\n"
            + "    d=min(d,lineDist(u,vec2(4.7,4.35),vec2(4.7,-3.2)));\n"
            + "    d=min(d,lineDist(u,vec2(3.4,5.),vec2(4.7,4.35)));\n"
            + "    return d;\n"
            + "}\n"
            + "void main(){\n"
            + "    vec3 n=normalize(N),v=normalize(V),r=reflect(-v,n);\n"
            + "    vec3 p=pos;\n"
            + "    float nv=clamp(dot(n,v),0.,1.);\n"
            + "    float edge=sq(1.-nv)*(1.-nv);\n"
            + "    float key=max(dot(n,vec3(-.54,.73,.42)),0.);\n"
            + "    // Broadbox from camera left, overhead diffuser and a narrow right kicker.\n"
            + "    // Use different lobe widths for the pearl shell, chrome and rubber.\n"
            + "    float forwardLight=smoothstep(-.55,.35,r.z);\n"
            + "    float x=r.x-.11*r.y;\n"
            + "    float y=r.y+.13*r.x;\n"
            + "    float left=exp(-sq((x+.71)*4.1)-sq((r.y-.31)*1.6))*forwardLight;\n"
            + "    float top=exp(-sq((y-.81)*6.)-sq((x+.18)*1.25));\n"
            + "    float right=exp(-sq((x-.92)*10.)-sq((r.y-.28)*1.5))*smoothstep(-.77,-.1,r.z);\n"
            + "    float strip=left+.68*top+.68*right;\n"
            + "    float hair=exp(-sq((r.y-.96)*21.)-sq((r.x+.18)*2.))\n"
            + "              +exp(-sq((x+.88)*19.)-sq((y-.18)*1.4))*forwardLight\n"
            + "              +.7*exp(-sq((x-.945)*32.)-sq((r.y-.21)*1.8))*forwardLight;\n"
            + "    float rim=edge*(.17+.17*state.w)*(.41+.59*max(n.y,0.));\n"
            + "    float c=.067+.117*key+.19*strip+.035*n.y+rim;\n"
            + "    float ao=1.;\n"
            + "    float alpha=part.x<1.5?1.-smoothstep(.04,.82,part.y):1.;\n"
            + "    vec3 tint=vec3(.968,.985,1.025)+vec3(.043,.02,-.025)*left+vec3(-.053,.007,.055)*right;\n"
            + "    if(mat<1.5){\n"
            + "        float arch=exp(-sq((p.x+8.)*.038));\n"
            + "        c+=.02*arch+.045*exp(-sq((p.x-12.)*.086))*smoothstep(-18.,-4.,p.y);\n"
            + "        c*=1.-.27*exp(-sq((p.y+1.64)*2.1));\n"
            + "        c*=.83;\n"
            + "        c+=.23*hair+.098*top*arch;\n"
            + "        c+=.11*exp(-sq((r.y-.65)*14.)-sq((r.x+.4)*1.4))*forwardLight;\n"
            + "        if(part.x>.5 && p.y>8.4){\n"
            + "            vec2 uv=(p.xz+vec2(18.05,0.))/vec2(19.3,6.55)+.5;\n"
            + "            float label=ink(uv);\n"
            + "            c*=1.-.67*ink(uv+vec2(.006,.023));\n"
            + "            c=mix(c,.78+.18*strip,label);\n"
            + "        }\n"
            + "        if(part.x<.5 && p.z< -19.9){\n"
            + "            float port=capsule(p.xy-vec2(0.,-10.),vec2(4.66,1.74),1.74);\n"
            + "            c=mix(c,.02+.24*step(-.28,port),1.-smoothstep(-.05,.06,port));\n"
            + "            if(abs(p.x)<3.55 && abs(p.y+10.)<.33)c=.32;\n"
            + "        }\n"
            + "        if(part.x<.5 && p.z>21.05){\n"
            + "            float d=capsule(p.xy-vec2(0.,-5.6),vec2(3.31,.47),.47);\n"
            + "            c=mix(c,.17,1.-smoothstep(.01,.25,d));\n"
            + "            float on=smoothstep(0.,.19,state.x);\n"
            + "            vec3 led=vec3(.73,.88,1.);\n"
            + "            vec3 light=on*led*(.33*exp(-max(d,0.)*1.65)+.85*(1.-smoothstep(-.15,.04,d)));\n"
            + "            gl_FragColor=vec4((tint*c+light)*alpha,alpha);return;\n"
            + "        }\n"
            + "    }else if(mat<2.5 || abs(mat-10.)<.5){\n"
            + "        float flags=smoothstep(.41,.51,abs(x+.14*y))*(1.-smoothstep(.83,.86,abs(x+.14*y)));\n"
            + "        c=.065+.25*key+.62*strip+.38*hair+.22*edge;\n"
            + "        if(mat>9.)c+=.182+.33*flags+.205*smoothstep(.62,.68,y);\n"
            + "        else c*=.42;\n"
            + "        if(part.x<.5 && p.z>21.05 && abs(p.x)<7. && p.y>-.85)c*=.25;\n"
            + "    }else if(mat<3.5){\n"
            + "        vec2 q=vec2(abs(p.x)-16.2,p.z+4.1);\n"
            + "        float d=capsule(q,vec2(13.9,12.8),10.8);\n"
            + "        float front=capsule(p.xz-vec2(0.,13.6),vec2(15.7,3.35),3.3);\n"
            + "        if(min(d,front)<0.)discard;\n"
            + "        c=.12+.102*key+.13*strip+.105*exp(-min(d,front)*3.);\n"
            + "        c*=.63+.37*smoothstep(-18.,-2.,p.z);\n"
            + "        float t=mix(state.y,state.z,smoothstep(-1.5,1.5,p.x));\n"
            + "        c*=1.-.59*exp(-max(0.,d)*.7)*(1.-smoothstep(0.,.24,t));\n"
            + "        vec2 u=vec2(abs(p.x)-28.8,p.z-6.6);\n"
            + "        float ring=length(u);\n"
            + "        if(ring<1.6) {\n"
            + "            vec2 uv=vec2(p.x<0.?-u.x:u.x,u.y)/2.9;\n"
            + "            float label=texture2D(logo,uv*vec2(.18,.22)+vec2(p.x<0.?.226:.742,.895)).a;\n"
            + "            c+=.24*max(label,1.-smoothstep(.01,.18,abs(ring-1.38)));\n"
            + "        }\n"
            + "    }else if(mat<4.5){\n"
            + "        c=(.076+.11*key+.16*strip)*clamp(.83+p.y*.065,.19,1.);\n"
            + "        c*=.55+.45*(p.x<0.?state.y:state.z);\n"
            + "    }else if(mat<5.5)c=.026+.031*key;\n"
            + "    else if(mat<6.5){\n"
            + "        c=.082+.062*key+.042*strip+.015*n.y;\n"
            + "        if(p.y>5.22){\n"
            + "            c+=.026*exp(-sq(p.x*.057));\n"
            + "            c+=.53*ink((p.xz-vec2(-5.65,13.6))/vec2(7.65,2.25)+.5);\n"
            + "            vec2 u=p.xz-vec2(4.,13.6);\n"
            + "            c+=.45*texture2D(logo,clamp(u/vec2(12.,2.3)+.5,0.,1.)*vec2(1.,.25)+vec2(0.,.5)).a;\n"
            + "        }else if(p.z>16.2 && abs(p.x)<11.3 && p.y>.24 && p.y<4.74){\n"
            + "            vec2 cell=fract(vec2(p.x*.87+.5,(p.y-.24)/.9))-.5;\n"
            + "            float d=length(cell);\n"
            + "            c*=.4+.6*smoothstep(.065,.18,d);\n"
            + "            c+=.193*(1.-smoothstep(.036,.17,length(cell-vec2(.035,-.115))));\n"
            + "        }\n"
            + "        c*=.58+.42*smoothstep(-.1,1.,p.y);\n"
            + "    }else if(mat<7.5){\n"
            + "        c=.092+.1*key+.13*strip+rim*.75+.104*(1.-smoothstep(-12.,12.,p.z));\n"
            + "        c*=.64+.36*smoothstep(.6,5.5,p.y);\n"
            + "        vec2 q=vec2(abs(p.x)-15.,p.z+1.);\n"
            + "        c*=1.-.54*exp(-dot(q,q)*.007)*(1.-smoothstep(0.,.48,mix(state.y,state.z,smoothstep(-5.,5.,p.x))));\n"
            + "        c+=.045*exp(-sq((p.x+11.)*.05));\n"
            + "        if(p.y>5.9){\n"
            + "            vec2 u=p.xz;\n"
            + "            if(abs(u.x)<5.2 && abs(u.y)<5.7){\n"
            + "                float line=relief(u);\n"
            + "                c+=.19*(1.-smoothstep(.12,.34,relief(u+vec2(-.16,.23))));\n"
            + "                c=mix(.034,c,smoothstep(.09,.24,line));\n"
            + "            }\n"
            + "        }\n"
            + "        c*=.65+.35*smoothstep(.0,4.,p.y);\n"
            + "    }else if(mat<8.5 || mat>13.5){\n"
            + "        float shell=mat<8.5?1.:0.;\n"
            + "        float occlusion=capsule(p.xz-vec2(0.,7.5),vec2(4.9,12.4),4.9);\n"
            + "        c=.077+.173*key+.21*strip+.095*hair+rim+.04*n.y;\n"
            + "        tint+=vec3(-.082,.015,.105)*smoothstep(.42,.98,r.y);\n"
            + "        if(shell>.5) {\n"
            + "            c*=.39+.61*smoothstep(-.18,2.65,occlusion+.94);\n"
            + "            c*=1.-.71*(1.-smoothstep(.04,.135,abs(p.y-3.12)));\n"
            + "            c*=1.-.44*(1.-smoothstep(.035,.107,abs(p.y+2.63)));\n"
            + "            // Wrap the two perforated areas around the barrel in millimetres.\n"
            + "            // Each recess has a shadowed bore and a small bevel facing the softbox.\n"
            + "            if(p.y<2.6 && p.y>-2.32) {\n"
            + "                float u=atan(p.z,max(.01,abs(p.x)))*8.28;\n"
            + "                vec2 vent=vec2(u-4.65,p.y-.18);\n"
            + "                bool rear=u<0.;\n"
            + "                if(rear) vent=vec2(u+6.8,p.y-.4);\n"
            + "                float row=floor(vent.y/.84+.5);\n"
            + "                float col=floor(vent.x/.91+.5-.5*mod(row,2.))+.5*mod(row,2.);\n"
            + "                if(abs(row)<=2. && abs(col)<=2. && (!rear || abs(row)<=1.) && abs(row)+abs(col)<=3.65) {\n"
            + "                    vec2 d=vent-vec2(col*.91,row*.84);\n"
            + "                    float radius=length(d);\n"
            + "                    c+=.195*(1.-smoothstep(.026,.088,abs(radius-.154)))*smoothstep(-.06,.11,-d.y);\n"
            + "                    c=mix(.019,c,smoothstep(.067,.152,radius));\n"
            + "                }\n"
            + "            }\n"
            + "        }\n"
            + "        if(shell<.5 && p.z>7.9 && p.y>2.1) {\n"
            + "            c*=1.-.78*(1.-smoothstep(.035,.12,abs(p.y-5.24)));\n"
            + "        }\n"
            + "        if(shell<.5 && abs(p.x)>4.48 && p.z>8. && p.z<17. && p.y>2.1 && p.y<5.1) {\n"
            + "            vec2 uv=vec2((p.z-12.52)*sign(p.x)/8.75,(p.y-3.88)/1.88)+.5;\n"
            + "            c+=.208*texture2D(logo,clamp(uv,0.,1.)*vec2(.82,.218)+vec2(.154,.52)).a;\n"
            + "        }\n"
            + "    }else if(mat<9.5){\n"
            + "        c=.104+.143*key+.032*strip+rim*.56+.02*n.y;\n"
            + "        c*=.32+.68*smoothstep(10.4,13.,length(p));\n"
            + "    }else if(mat>12.5)c=.048+.085*key+.124*strip;\n"
            + "    else if(mat>11.5){\n"
            + "        vec2 uv=vec2(p.x,p.z-14.3);\n"
            + "        float rad=capsule(uv,vec2(.81,2.99),.81);\n"
            + "        vec2 mesh=vec2(uv.x+uv.y,uv.x-uv.y)*2.65;\n"
            + "        float dotGrid=length(fract(mesh)-.5);\n"
            + "        c=mix(.12,.42+.19*key+.22*strip+.21*smoothstep(.08,.36,dotGrid),1.-smoothstep(-.14,-.01,rad));\n"
            + "    }else {\n"
            + "        float dir=part.x<2.5?1.:-1.;\n"
            + "        float sweep=.5+.5*dot(r,vec3(-.78,.45,.42));\n"
            + "        c=.122+.08*key+.094*strip+.065*sweep+.053*exp(-sq((p.x+2.)*.28));\n"
            + "        c+=.046*(1.-smoothstep(-3.,5.,p.z));\n"
            + "        c*=.43+.57*smoothstep(.0,.31,capsule(p.xz-vec2(0.,14.3),vec2(.84,3.02),.84));\n"
            + "        vec2 uv=vec2(-dir*(p.z-3.25)/10.65,dir*p.x/4.05)+.5;\n"
            + "        float mark=ink(uv);\n"
            + "        c*=1.-.53*ink(uv+vec2(.006,.017));\n"
            + "        c=mix(c,.8+.09*sweep+.084*cos(p.z*.58+r.y*3.5)+.07*strip,mark);\n"
            + "    }\n"
            + "    if(part.x<.5 && mat>2.5)ao*=.4+.6*smoothstep(.05,.75,state.x);\n"
            + "    if(part.x>1.5){\n"
            + "        ao*=mix(.46+.54*smoothstep(-1.,7.,p.y),1.,smoothstep(0.,.4,part.y));\n"
            + "        ao*=.33+.67*smoothstep(0.,.48,max(state.x,part.y));\n"
            + "        if(mat<10.)c+=part.y*(.022+.044*key+.085*edge);\n"
            + "    }\n"
            + "    float grain=fract(52.982*fract(dot(gl_FragCoord.xy,vec2(.06711,.005838))))-.5;\n"
            + "    gl_FragColor=vec4(alpha*tint*(c*ao+(mat<1.5?.032:(mat>7.5?.079:.024))*grain),alpha);\n"
            + "}\n"
            + "\n";

    private static final class Model {
        final int[] ends;
        final boolean night;
        final int matrix,lens,state,part;
        final float[] view=new float[16],m=new float[16];

        Model(boolean night) {
            this.night=night;
            int program=glCreateProgram();
            glAttachShader(program,compile(GL_VERTEX_SHADER,VERT));
            glAttachShader(program,compile(GL_FRAGMENT_SHADER,FRAG));
            glBindAttribLocation(program,0,"xyz");
            glBindAttribLocation(program,1,"normal");
            glBindAttribLocation(program,2,"material");
            glLinkProgram(program);
            int[] ok=new int[1];
            glGetProgramiv(program,GL_LINK_STATUS,ok,0);
            if(ok[0]==0) throw new IllegalStateException(glGetProgramInfoLog(program));
            glUseProgram(program);
            matrix=glGetUniformLocation(program,"model");
            lens=glGetUniformLocation(program,"lens");
            state=glGetUniformLocation(program,"state");
            part=glGetUniformLocation(program,"part");
            glEnable(GL_DEPTH_TEST);
            glDepthFunc(GL_LEQUAL);
            glClearColor(0,0,0,0);
            Mesh mesh=new Mesh();
            mesh.upload();
            ends=mesh.ends;
            Bitmap mark=Bitmap.createBitmap(384,256,Bitmap.Config.ARGB_8888);
            Canvas c=new Canvas(mark);
            Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setColor(Color.WHITE);
            p.setTextSize(144);
            p.setTypeface(Typeface.create("sans-serif-black",Typeface.BOLD));
            // Wide, flat-sided silver wordmark as seen on the left of the cover.
            Path lettering=new Path();
            lettering.setFillType(Path.FillType.EVEN_ODD);
            lettering.moveTo(10,117); lettering.lineTo(56,10); lettering.lineTo(91,10);
            lettering.lineTo(135,117); lettering.lineTo(100,117); lettering.lineTo(92,97);
            lettering.lineTo(51,97); lettering.lineTo(44,117); lettering.close();
            lettering.moveTo(60,74); lettering.lineTo(72,42); lettering.lineTo(84,74); lettering.close();
            lettering.moveTo(142,117); lettering.lineTo(142,10); lettering.lineTo(172,10);
            lettering.lineTo(172,53); lettering.lineTo(214,10); lettering.lineTo(255,10);
            lettering.lineTo(201,61); lettering.lineTo(257,117); lettering.lineTo(213,117);
            lettering.lineTo(172,74); lettering.lineTo(172,117); lettering.close();
            lettering.moveTo(369,14); lettering.cubicTo(335,6,258,-2,258,64);
            lettering.cubicTo(258,126,332,125,373,113); lettering.lineTo(373,52);
            lettering.lineTo(317,52); lettering.lineTo(317,76); lettering.lineTo(342,76);
            lettering.lineTo(342,93); lettering.cubicTo(315,98,291,95,291,64);
            lettering.cubicTo(291,33,326,28,369,39); lettering.close();
            c.drawPath(lettering,p);
            p.setTextScaleX(1);
            p.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
            p.setTextSize(49);
            p.setTextScaleX(346f/p.measureText("│ N SERIES"));
            c.drawText("│ N SERIES",16,181,p);
            p.setTextSize(54);
            p.setTextScaleX(1);
            c.drawText("L",72,247,p);
            c.drawText("R",266,247,p);
            glGenTextures(1,ok,0);
            glBindTexture(GL_TEXTURE_2D,ok[0]);
            GLUtils.texImage2D(GL_TEXTURE_2D,0,mark,0);
            mark.recycle();
            glGenerateMipmap(GL_TEXTURE_2D);
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_LINEAR_MIPMAP_LINEAR);
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE);
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE);
        }
        static int compile(int type,String src) {
            int id=glCreateShader(type);
            glShaderSource(id,src);
            glCompileShader(id);
            int[] ok=new int[1];
            glGetShaderiv(id,GL_COMPILE_STATUS,ok,0);
            if(ok[0]==0) throw new IllegalStateException(glGetShaderInfoLog(id));
            return id;
        }
        void render(int id,float extraction) {
            int start=id==0?0:ends[id-1];
            glUniformMatrix4fv(matrix,1,false,m,0);
            glUniform2f(part,id,extraction);
            glDrawElements(GL_TRIANGLES,ends[id]-start,GL_UNSIGNED_SHORT,start*2);
        }
        // Resolve four shaded samples per visible pixel, including the grille,
        // specular highlights and printed marks that edge-only MSAA misses.
        private int fb,color,depth,tw,th;
        private final boolean canResolve=glGetString(GL_VERSION).startsWith("OpenGL ES 3");
        private void resize(int w,int h) {
            if(w==tw && h==th) return;
            tw=w;th=h;
            if(!canResolve || (long)w*h>1600000L) {releaseTarget();return;}
            int[] ids=new int[2];
            if(fb==0) {
                glGenFramebuffers(1,ids,0); fb=ids[0];
                glGenRenderbuffers(2,ids,0); color=ids[0]; depth=ids[1];
            }
            glBindFramebuffer(GL_FRAMEBUFFER,fb);
            glBindRenderbuffer(GL_RENDERBUFFER,color);
            glRenderbufferStorage(GL_RENDERBUFFER,GLES30.GL_RGBA8,w*2,h*2);
            glFramebufferRenderbuffer(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_RENDERBUFFER,color);
            glBindRenderbuffer(GL_RENDERBUFFER,depth);
            glRenderbufferStorage(GL_RENDERBUFFER,GL_DEPTH_COMPONENT16,w*2,h*2);
            glFramebufferRenderbuffer(GL_FRAMEBUFFER,GL_DEPTH_ATTACHMENT,GL_RENDERBUFFER,depth);
            if(glCheckFramebufferStatus(GL_FRAMEBUFFER)!=GL_FRAMEBUFFER_COMPLETE || glGetError()!=GL_NO_ERROR)
                releaseTarget();
            if(Log.isLoggable(TAG,Log.DEBUG)) Log.d(TAG,"target "+w+"x"+h+" scale="+(fb==0?1:2));
        }
        private void releaseTarget() {
            glBindFramebuffer(GL_FRAMEBUFFER,0);
            if(fb!=0){
                glDeleteFramebuffers(1,new int[]{fb},0);
                glDeleteRenderbuffers(2,new int[]{color,depth},0);
                fb=color=depth=0;
            }
        }
        void draw(int w,int h,float open,float left,float right,float hidden) {
            resize(w,h);
            glBindFramebuffer(GL_FRAMEBUFFER,fb);
            int scale=fb!=0?2:1;
            glViewport(0,0,w*scale,h*scale);
            glClear(GL_COLOR_BUFFER_BIT|GL_DEPTH_BUFFER_BIT);
            glUniform4f(state,open,left,right,night?1:0);
            float out=Math.max(left,right);
            float o=Math.min(1,Math.max(open,out));
            float height=Math.max(61+31*o+7*out, (87+37*out)*h/w);
            glUniform3f(lens,2f*h/(height*w),2f/height,0);
            Matrix.setIdentityM(view,0);
            Matrix.translateM(view,0,0,6-14*o-6*out,0);
            Matrix.rotateM(view,0,12+21*o-16*out,1,0,0);
            Matrix.rotateM(view,0,3+11*o-14*out,0,1,0);
            System.arraycopy(view,0,m,0,16);
            if(hidden<.82f) {
            Matrix.translateM(m,0,0,-31*hidden,-55*hidden);
            Matrix.scaleM(m,0,1-.32f*hidden,1-.32f*hidden,1-.32f*hidden);
            render(0,hidden);
            Matrix.translateM(m,0,0,0,-19.85f);
            Matrix.rotateM(m,0,-106*open,1,0,0);
            Matrix.translateM(m,0,0,0,19.85f);
            render(1,hidden);
            }
            ear(-1,left,hidden);
            ear(1,right,hidden);
            if(fb!=0) {
                glBindFramebuffer(GLES30.GL_DRAW_FRAMEBUFFER,0);
                GLES30.glBlitFramebuffer(0,0,w*2,h*2,0,0,w,h,GL_COLOR_BUFFER_BIT,GL_LINEAR);
                glBindFramebuffer(GL_FRAMEBUFFER,0);
                if(glGetError()!=GL_NO_ERROR) {
                    releaseTarget();
                    draw(w,h,open,left,right,hidden);
                }
            }
        }
        void ear(int side,float t,float hidden) {
            System.arraycopy(view,0,m,0,16);
            float f=t*(.55f+.45f*t*(3-2*t));
            float arc=(float)Math.sin(Math.PI*t);
            float turn=t*(.6f+.4f*t*(3-2*t));
            Matrix.translateM(m,0,side*(14.15f+25.8f*f+4.3f*arc),-2.6f+54.5f*t+3*arc,-6.1f+20*f+6*arc);
            Matrix.rotateM(m,0,side*(32-42*turn-9*arc),0,1,0);
            Matrix.rotateM(m,0,69*turn,1,0,0);
            Matrix.rotateM(m,0,side*(14*turn+6*arc-25*hidden),0,1,0);
            Matrix.rotateM(m,0,side*19*arc,0,0,1);
            if(hidden>0){
                // Match the two staggered poses of the AKG product artwork.
                m[12]+=((side<0?-23.9f:20.3f)-m[12])*hidden;
                m[13]+=((side<0?-1.5f:23.4f)-m[13])*hidden;
                Matrix.rotateM(m,0,side*28*hidden,0,0,1);
                Matrix.scaleM(m,0,1+.71f*hidden,1+.71f*hidden,1+.71f*hidden);
            }
            render(side<0?2:3,t);
        }
    }
}
