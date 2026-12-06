package dev.butlerhome.launcher;

import android.app.WallpaperManager;
import android.app.job.*;
import android.content.*;
import android.database.Cursor;
import android.graphics.*;
import android.net.Uri;
import android.os.*;
import android.provider.DocumentsContract;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import java.util.function.BooleanSupplier;

/** Scoped folder input, one serialized image pipeline, and one last-good crop shared with glass. */
final class WallpaperRotation {
    static final long INTERVAL=30*60*1000L;
    static final int JOB=61428,REQUEST_FOLDER=61;
    private static final ExecutorService WORK=Executors.newSingleThreadExecutor();
    // The periodic job shares this process and may already be preparing a photo on Home entry.
    private static volatile boolean transitionProtected;
    static void protectTransition(boolean protect){transitionProtected=protect;}
    interface Clock {long now();}
    interface Sink {int apply(Bitmap image)throws IOException;}
    static final class SystemSink implements Sink {
        final WallpaperManager manager;
        SystemSink(Context c){manager=c.getSystemService(WallpaperManager.class);}
        public int apply(Bitmap image)throws IOException {
            if(!manager.isWallpaperSupported()||!manager.isSetWallpaperAllowed())throw new IOException("Wallpaper changes are unavailable");
            // Home only. Android replaces the home engine; never target FLAG_LOCK or call clear().
            return manager.setBitmap(image,new Rect(0,0,image.getWidth(),image.getHeight()),false,WallpaperManager.FLAG_SYSTEM);
        }
    }
    static final class Frame {
        final LensImage lens;final String generation;final int width,height;
        final android.app.WallpaperColors colors;
        Frame(LensImage value,String key,int w,int h){
            lens=value;generation=key;width=w;height=h;
            colors=android.app.WallpaperColors.fromBitmap(lens.sharp);
            lens.sharp.prepareToDraw();
            lens.frosted.prepareToDraw();
        }
    }
    static final class Result {
        final Frame frame;final String error;final boolean changed;
        Result(Frame f,String e,boolean c){frame=f;error=e;changed=c;}
    }
    final Context context;final SharedPreferences prefs;final Clock clock;final Sink sink;
    private final Handler main=new Handler(Looper.getMainLooper());private volatile int generation;private volatile boolean closed;
    private static Frame cachedFrame;
    WallpaperRotation(Context context){this(context,System::currentTimeMillis,new SystemSink(context));}
    WallpaperRotation(Context c,Clock time,Sink output){context=c.getApplicationContext();prefs=context.getSharedPreferences("wallpaper_rotation",0);clock=time;sink=output;}
    boolean enabled(){return prefs.getBoolean("enabled",false);}
    boolean configured(){return !prefs.getString("tree","").isEmpty();}
    long nextDelay(){long now=clock.now(),next=prefs.getLong("nextAt",now+INTERVAL);return Math.max(1000,Math.min(INTERVAL,next-now));}
    void close(){closed=true;generation++;main.removeCallbacksAndMessages(null);}
    Intent folderIntent(){return new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION|Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);}
    void choose(Uri tree,int flags,int width,int height,Consumer<Result> done){
        if(tree==null||(flags&Intent.FLAG_GRANT_READ_URI_PERMISSION)==0){done.accept(new Result(null,"No readable folder was selected",false));return;}
        try{context.getContentResolver().takePersistableUriPermission(tree,Intent.FLAG_GRANT_READ_URI_PERMISSION);}catch(SecurityException e){done.accept(new Result(null,"This folder cannot keep read access. Choose another folder.",false));return;}
        submit(()->rotate(tree,width,height,true,()->true),done);
    }
    void restore(int width,int height,Consumer<Result> done){
        submit(()->new Result(load(width,height),null,false),done);
    }
    void refresh(int width,int height,Consumer<Result> done){
        refresh(width,height,()->!transitionProtected,done);
    }
    void refresh(int width,int height,BooleanSupplier allowed,Consumer<Result> done){submit(()->{
        if(closed||!allowed.getAsBoolean())return new Result(null,null,false);
        if(!configured())return new Result(null,null,false);
        long now=clock.now(),next=prefs.getLong("nextAt",0);
        if(enabled()&&(now>=next||now<prefs.getLong("changedAt",0)))return rotate(Uri.parse(prefs.getString("tree","")),width,height,false,allowed);
        return new Result(load(width,height),null,false);
    },done);}
    void pause(){prefs.edit().putBoolean("enabled",false).commit();schedule(context);}
    void resume(){prefs.edit().putBoolean("enabled",true).apply();schedule(context);}
    private void submit(Callable<Result> work,Consumer<Result> done){int ticket=generation;WORK.execute(()->{Result result;try{result=work.call();}catch(Exception e){result=new Result(null,"Couldn't read the wallpaper folder. The last image is kept.",false);android.util.Log.w("ButlerHome","Wallpaper input",e);}Result value=result;main.post(()->{if(ticket==generation)done.accept(value);});});}
    private boolean hasGrant(Uri tree){for(UriPermission grant:context.getContentResolver().getPersistedUriPermissions())if(grant.isReadPermission()&&tree.equals(grant.getUri()))return true;return false;}
    private ArrayList<Uri> images(Uri tree)throws IOException {
        if(!hasGrant(tree))throw new IOException("Folder access was removed. Choose the folder again.");
        Uri children=DocumentsContract.buildChildDocumentsUriUsingTree(tree,DocumentsContract.getTreeDocumentId(tree));ArrayList<Uri> result=new ArrayList<>();
        String[] columns={DocumentsContract.Document.COLUMN_DOCUMENT_ID,DocumentsContract.Document.COLUMN_MIME_TYPE};
        try(Cursor cursor=context.getContentResolver().query(children,columns,null,null,null)){
            if(cursor==null)throw new IOException("Folder is unavailable");int inspected=0;
            while(cursor.moveToNext()){if(inspected++>=2048)throw new IOException("Choose a folder with at most 2,048 items");String mime=cursor.getString(1);if(mime!=null&&mime.startsWith("image/"))result.add(DocumentsContract.buildDocumentUriUsingTree(tree,cursor.getString(0)));}
        }catch(SecurityException|IllegalArgumentException e){throw new IOException("Folder access was removed. Choose the folder again.",e);}
        return result;
    }
    private Result rotate(Uri tree,int screenWidth,int screenHeight,boolean choosing,BooleanSupplier allowed){
        String oldTree=prefs.getString("tree","");File nextFile=null;
        try{
            ArrayList<Uri> candidates=images(tree);if(candidates.isEmpty())throw new IOException("No readable images in this folder. The last wallpaper is kept.");
            Collections.shuffle(candidates);
            String previous=prefs.getString("source","");
            if(candidates.size()>1)candidates.removeIf(uri->uri.toString().equals(previous));
            long now=clock.now();
            if(!allowed.getAsBoolean())return new Result(null,null,false);
            Bitmap crop=null;Uri selected=null;IOException decodeFailure=null;
            for(int n=0;n<Math.min(16,candidates.size());n++){Uri uri=candidates.get(n);try{crop=decode(uri,screenWidth,screenHeight);selected=uri;break;}catch(IOException|RuntimeException e){decodeFailure=new IOException("Some images could not be opened",e);}}
            if(crop==null)throw new IOException("No supported image could be decoded. The last wallpaper is kept.",decodeFailure);
            if(!allowed.getAsBoolean())return new Result(null,null,false);
            LensImage prepared=LensImage.prepare(crop,context.getResources().getDisplayMetrics().density,screenWidth);
            File directory=new File(context.getFilesDir(),"wallpaper_rotation");if(!directory.exists()&&!directory.mkdirs())throw new IOException("Wallpaper cache is unavailable");
            nextFile=new File(directory,UUID.randomUUID()+".png");try(FileOutputStream output=new FileOutputStream(nextFile)){if(!crop.compress(Bitmap.CompressFormat.PNG,100,output))throw new IOException("Couldn't save image");output.getFD().sync();}
            if(closed||!allowed.getAsBoolean()||(!choosing&&!enabled())){nextFile.delete();return new Result(null,null,false);}
            int wallpaperId=sink.apply(crop);if(wallpaperId<=0)throw new IOException("Android did not apply the wallpaper. The last image is kept.");
            boolean saved=prefs.edit().putString("tree",tree.toString()).putString("source",selected.toString()).putString("file",nextFile.getName()).putInt("wallpaperId",wallpaperId).putInt("width",screenWidth).putInt("height",screenHeight).putLong("changedAt",now).putLong("nextAt",now+INTERVAL).putBoolean("enabled",choosing||enabled()).remove("error").commit();
            if(!saved)throw new IOException("Wallpaper applied, but rotation could not be saved. Reopen the folder chooser.");
            String key=nextFile.getName();File[] cached=directory.listFiles();if(cached!=null)for(File file:cached)if(!file.equals(nextFile))file.delete();
            if(choosing&&!oldTree.isEmpty()&&!oldTree.equals(tree.toString()))release(Uri.parse(oldTree));schedule(context);
            cachedFrame=new Frame(prepared,key,screenWidth,screenHeight);return new Result(cachedFrame,null,true);
        }catch(Exception error){
            // Keep the last-good cache and current folder on failed selection/rotation.
            if(nextFile!=null&&!nextFile.getName().equals(prefs.getString("file","")))nextFile.delete();
            if(choosing&&!tree.toString().equals(oldTree))release(tree);
            String message=error.getMessage()==null?"Wallpaper unavailable; the last image is kept.":error.getMessage();prefs.edit().putString("error",message).putLong("nextAt",clock.now()+INTERVAL).commit();
            Frame old=null;try{old=load(screenWidth,screenHeight);}catch(IOException ignored){}return new Result(old,message,false);
        }
    }
    private void release(Uri uri){try{context.getContentResolver().releasePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION);}catch(SecurityException ignored){}}
    private Bitmap decode(Uri uri,int width,int height)throws IOException {
        int[] target=bounded(width,height);Bitmap input=ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.getContentResolver(),uri),(decoder,info,source)->{
            int w=info.getSize().getWidth(),h=info.getSize().getHeight();float factor=Math.min(1,Math.min(3072f/w,3072f/h));decoder.setTargetSize(Math.max(1,Math.round(w*factor)),Math.max(1,Math.round(h*factor)));decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);decoder.setOnPartialImageListener(e->false);
        });
        Bitmap result=Bitmap.createBitmap(target[0],target[1],Bitmap.Config.ARGB_8888);float scale=Math.max(target[0]/(float)input.getWidth(),target[1]/(float)input.getHeight());float w=input.getWidth()*scale,h=input.getHeight()*scale;Canvas canvas=new Canvas(result);canvas.drawColor(Color.BLACK);canvas.drawBitmap(input,null,new RectF((target[0]-w)/2,(target[1]-h)/2,(target[0]+w)/2,(target[1]+h)/2),new Paint(Paint.FILTER_BITMAP_FLAG));input.recycle();return result;
    }
    private int[] bounded(int width,int height){float scale=Math.min(1,Math.min(1440f/Math.max(1,width),2560f/Math.max(1,height)));return new int[]{Math.max(1,Math.round(width*scale)),Math.max(1,Math.round(height*scale))};}
    private Frame load(int width,int height)throws IOException {
        String file=prefs.getString("file","");if(file.isEmpty())return null;if(cachedFrame!=null&&cachedFrame.generation.equals(file)&&cachedFrame.width==width&&cachedFrame.height==height)return cachedFrame;File path=new File(new File(context.getFilesDir(),"wallpaper_rotation"),file);Bitmap bitmap=BitmapFactory.decodeFile(path.getPath());if(bitmap==null)throw new IOException("Saved wallpaper is unavailable. Choose the folder again.");cachedFrame=new Frame(LensImage.prepare(bitmap,context.getResources().getDisplayMetrics().density,width),file,width,height);return cachedFrame;
    }
    static void schedule(Context context){SharedPreferences prefs=context.getSharedPreferences("wallpaper_rotation",0);JobScheduler jobs=context.getSystemService(JobScheduler.class);if(!prefs.getBoolean("enabled",false)||prefs.getString("tree","").isEmpty()){jobs.cancel(JOB);return;}if(jobs.getPendingJob(JOB)==null)jobs.schedule(new JobInfo.Builder(JOB,new ComponentName(context,WallpaperRotationJob.class)).setPeriodic(INTERVAL,5*60*1000L).setPersisted(true).build());}
}
