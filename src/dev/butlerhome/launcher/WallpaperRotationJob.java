package dev.butlerhome.launcher;
import android.app.job.*;
/** Android may defer in Doze; visible home catches up once without a wake lock. */
public final class WallpaperRotationJob extends JobService {
    private WallpaperRotation rotation;
    @Override public boolean onStartJob(JobParameters parameters){rotation=new WallpaperRotation(this);int width=rotation.prefs.getInt("width",1080),height=rotation.prefs.getInt("height",2400);rotation.refresh(width,height,result->{jobFinished(parameters,false);rotation=null;});return true;}
    @Override public boolean onStopJob(JobParameters parameters){if(rotation!=null)rotation.close();rotation=null;return false;}
}
