package app.local.yandexmusicbld;

import android.content.Context;
import android.graphics.SurfaceTexture;
import android.opengl.*;
import android.view.*;
import java.util.concurrent.ExecutorService;
import java.nio.*;
import static android.opengl.EGL14.*;
import static android.opengl.GLES20.*;

/**
 * An isolated GL producer for the profile. The UI submits the latest
 * spectrum only if the previous frame has left the worker. A slow GPU
 * cannot build a queue of old beats or block a touch or audio callback.
 */
final class PulseSurface extends TextureView implements TextureView.SurfaceTextureListener {
    private static final ExecutorService gpu=Workers.pool("profile-gl",1);
    // Accessed on the GL worker only. During a quick return or rotation
    // two TextureViews can briefly have a live context on the same thread.
    private static Driver bound;
    private final ProfileBanner host;
    private final int background;
    private Driver driver;
    private boolean failed,delivered;
    private int attempts;

    PulseSurface(Context context,ProfileBanner owner){
        super(context);
        host=owner; background=Art.BANNER;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        setOpaque(true);
        setClickable(false);setFocusable(false);
        setAlpha(.001f);setPivotX(0);setPivotY(0);
        setSurfaceTextureListener(this);
    }

    boolean available(){return !failed&&driver!=null;}
    boolean presented(){return delivered&&getAlpha()>=1f;}
    boolean canRest(){return presented()&&driver!=null&&!driver.sleeping&&!driver.resized&&!driver.busy;}
    int frames(){return driver==null?0:driver.frames;}
    void submit(String program,float tick,ProfileAudio sound){
        Driver d=driver;
        if(d==null||d.busy||failed)return;
        d.program=program;
        d.time=tick;
        d.low=sound.bass;d.middle=sound.mid;d.high=sound.air;d.attack=sound.flash;
        d.busy=true;
        gpu.execute(d);
    }
    void suspend(){
        Driver d=driver;
        if(d!=null&&!d.sleeping){
            d.sleeping=true;
            gpu.execute(d::close);
        }
    }
    void resume(){
        if(driver!=null)driver.sleeping=false;
    }
    @Override public void onSurfaceTextureAvailable(SurfaceTexture surface,int w,int h){
        if(!failed){
            driver=new Driver(surface);
            host.wake();
        }
    }
    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture texture){
        Driver d=driver;driver=null;
        animate().cancel();setAlpha(.001f);delivered=false;
        if(d==null)return true;
        d.gone=true;
        // The GL worker can still be in eglSwapBuffers. Release the texture
        // there, strictly after the last callback referencing this surface.
        gpu.execute(()->{try{d.close();}finally{texture.release();}});
        return false;
    }
    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture texture,int w,int h){
        if(driver!=null)driver.resized=true;
        host.wake();
    }
    @Override public void onSurfaceTextureUpdated(SurfaceTexture texture){
        if(driver==null||delivered||failed)return;
        delivered=true;
        if(RsStrip.effects())animate().alpha(1).setDuration(135).setInterpolator(RsMotion.MOVE).start();
        else setAlpha(1f);
    }

    private void lost(Driver error){
        if(driver!=error)return;
        delivered=false;animate().cancel();setAlpha(.001f);
        if(++attempts>1){
            failed=true;
            Journal.event("profile_shader_fallback",1);
        }
        host.wake();
    }
    private static final String VERTEX="#version 300 es\n"+
        "void main(){ vec2 p=vec2(float((gl_VertexID<<1)&2),float(gl_VertexID&2));"+
        "gl_Position=vec4(p*2.-1.,0.,1.);}";
    private static final String LEGACY="attribute vec2 pos; void main(){gl_Position=vec4(pos,0.,1.);}";
    private static void require(boolean ok){
        if(!ok)throw new IllegalStateException("Profile GLES context or program unavailable");
    }
    private static void attach(int id,int type,String source){
        int shader=glCreateShader(type);
        try{
            glShaderSource(shader,source);glCompileShader(shader);
            int[] passed=new int[1];
            glGetShaderiv(shader,GL_COMPILE_STATUS,passed,0);require(passed[0]!=0);
            glAttachShader(id,shader);
        }finally{glDeleteShader(shader);}
    }

    private final class Driver implements Runnable {
        final SurfaceTexture texture;
        final PulseField field=new PulseField();
        volatile boolean gone,busy,resized=true,sleeping;
        volatile int frames;
        float time,low,middle,high,attack;
        String program;
        private EGLDisplay display=EGL_NO_DISPLAY;
        private EGLContext context=EGL_NO_CONTEXT;
        private EGLSurface surface=EGL_NO_SURFACE;
        private int id,clock,levels,rays,resolution;
        private final int[] size=new int[2];
        private FloatBuffer triangle;
        Driver(SurfaceTexture texture){this.texture=texture;}

        private void start(int version){
            display=eglGetDisplay(EGL_DEFAULT_DISPLAY);
            require(display!=EGL_NO_DISPLAY&&eglInitialize(display,size,0,size,1));
            EGLConfig[] choices=new EGLConfig[1];
            int[] config={EGL_SURFACE_TYPE,EGL_WINDOW_BIT,EGL_RENDERABLE_TYPE,version==3?0x40:EGL_OPENGL_ES2_BIT,
                EGL_RED_SIZE,8,EGL_GREEN_SIZE,8,EGL_BLUE_SIZE,8,EGL_ALPHA_SIZE,8,
                EGL_STENCIL_SIZE,0,EGL_DEPTH_SIZE,0,EGL_NONE};
            require(eglChooseConfig(display,config,0,choices,0,1,size,0)&&size[0]>0);
            context=eglCreateContext(display,choices[0],EGL_NO_CONTEXT,
                new int[]{EGL_CONTEXT_CLIENT_VERSION,version,EGL_NONE},0);
            require(context!=EGL_NO_CONTEXT);
            Surface output=new Surface(texture);
            try{surface=eglCreateWindowSurface(display,choices[0],output,new int[]{EGL_NONE},0);}
            finally{output.release();}
            require(surface!=EGL_NO_SURFACE&&eglMakeCurrent(display,surface,surface,context));
            bound=this;
            id=glCreateProgram();require(id!=0);
            String fragment=program;
            if(version==2)fragment=fragment.replace("#version 300 es",
                "#version 100\n#extension GL_OES_standard_derivatives : require")
                .replace("out vec4 outColor;","").replace("outColor=","gl_FragColor=");
            attach(id,GL_VERTEX_SHADER,version==3?VERTEX:LEGACY);
            attach(id,GL_FRAGMENT_SHADER,fragment);
            if(version==2)glBindAttribLocation(id,0,"pos");
            glLinkProgram(id);
            glGetProgramiv(id,GL_LINK_STATUS,size,0);require(size[0]!=0);
            glUseProgram(id);
            if(version==2){
                triangle=ByteBuffer.allocateDirect(6*4).order(ByteOrder.nativeOrder()).asFloatBuffer();
                triangle.put(new float[]{-1,-1,3,-1,-1,3}).position(0);
                glEnableVertexAttribArray(0);glVertexAttribPointer(0,2,GL_FLOAT,false,0,triangle);
            }
            resolution=glGetUniformLocation(id,"res");clock=glGetUniformLocation(id,"time");
            rays=glGetUniformLocation(id,"rays[0]");levels=glGetUniformLocation(id,"sound");
            int backdrop=glGetUniformLocation(id,"backdrop");
            require(resolution>=0&&clock>=0&&rays>=0&&levels>=0&&backdrop>=0);
            // A banner belongs to one theme. No palette reads or blending
            // over another Android layer are needed in the render loop.
            glUniform4f(backdrop,android.graphics.Color.red(background)/255f,
                android.graphics.Color.green(background)/255f,android.graphics.Color.blue(background)/255f,1f);
            glDisable(GL_DITHER);
            resized=true;
        }
        @Override public void run(){
            try{
                if(gone||sleeping)return;
                if(id==0){
                    android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DEFAULT+6);
                    try{start(3);}
                    catch(RuntimeException e){close();if(gone||sleeping)return;start(2);}
                }
                if(gone||sleeping)return;
                if(bound!=this){
                    require(eglMakeCurrent(display,surface,surface,context));
                    bound=this;
                }
                if(resized){
                    resized=false;
                    require(eglQuerySurface(display,surface,EGL_WIDTH,size,0)&&
                        eglQuerySurface(display,surface,EGL_HEIGHT,size,1));
                    glViewport(0,0,size[0],size[1]);
                    glUniform2f(resolution,size[0],size[1]);
                }
                field.update(time,low,middle,high,attack);
                glUniform1f(clock,time);
                glUniform4f(levels,low,middle,high,attack);
                glUniform4fv(rays,PulseField.COUNT,field.jets,0);
                glDrawArrays(GL_TRIANGLES,0,3);
                require(eglSwapBuffers(display,surface));
                frames++;
            }catch(RuntimeException|OutOfMemoryError error){
                close();
                if(!gone)Net.ui.post(()->lost(this));
            }finally{busy=false;}
        }
        void close(){
            if(display==EGL_NO_DISPLAY)return;
            if(bound==this){
                if(id!=0)glDeleteProgram(id);
                eglMakeCurrent(display,EGL_NO_SURFACE,EGL_NO_SURFACE,EGL_NO_CONTEXT);
                bound=null;
            }
            id=0;
            if(surface!=EGL_NO_SURFACE)eglDestroySurface(display,surface);
            if(context!=EGL_NO_CONTEXT)eglDestroyContext(display,context);
            eglTerminate(display);
            if(bound==null)eglReleaseThread();
            surface=EGL_NO_SURFACE;context=EGL_NO_CONTEXT;display=EGL_NO_DISPLAY;
            triangle=null;
        }
    }
}
