package dev.butlerhome.launcher;

import android.Manifest;
import android.app.KeyguardManager;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProviderInfo;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationManager;
import android.net.Uri;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import java.util.ArrayList;
import java.util.List;

/** Renew the coarse forecast area while Widgets is visible, only after Android consent. */
final class WidgetWeatherLocation {
    static final int REQUEST_PERMISSION = 4821;
    private static final String COARSE = Manifest.permission.ACCESS_COARSE_LOCATION;
    private static final String PACKAGE = Companion.PACKAGE;
    private static final String PROVIDER = PACKAGE + ".WeatherWidget";
    private static final String TAG = "ButlerWeather";
    private static final long MAX_FIX_AGE_MS = 90_000;
    private static final long FIX_TIMEOUT_MS = 25_000;

    private static final long REFRESH_MS = 15 * 60_000;
    private static final long FIRST_RETRY_MS = 60_000;

    private final HomeActivity home;
    private final AppWidgetManager widgets;
    private final LocationManager locations;
    private final KeyguardManager keyguard;
    private final PowerManager power;
    private final SharedPreferences preferences;
    private final Handler main = new Handler(Looper.getMainLooper());
    private long retryDelay = FIRST_RETRY_MS;
    private boolean visited;
    private final Runnable renew = this::renewVisible;
    private Attempt request;
    private long lastSample;

    private final class Attempt {
        final List<CancellationSignal> sources = new ArrayList<>(2);
        final Runnable expire = () -> finish(this, null);
    }

    WidgetWeatherLocation(HomeActivity home, AppWidgetManager widgets) {
        this.home = home;
        this.widgets = widgets;
        locations = home.getSystemService(LocationManager.class);
        keyguard = home.getSystemService(KeyguardManager.class);
        power = home.getSystemService(PowerManager.class);
        preferences = home.getSharedPreferences("weather_location", 0);
    }

    private void renewVisible() {
        visited = false;
        home.syncWidgetVisibility();
    }

    private boolean allowed() {
        return home.checkSelfPermission(COARSE) == PackageManager.PERMISSION_GRANTED;
    }

    void settings() {
        if (allowed()) {
            boolean enabled = locations != null && locations.isLocationEnabled();
            String message = enabled
                ? "The forecast uses your approximate location when the Widgets page is visible."
                : "Android location is off. Weather uses a saved forecast until a location is available.";
            new Glass.Builder(home).setTitle("Weather location").setMessage(message)
                .setPositiveButton("Done", null).show();
            return;
        }
        boolean blocked = preferences.getBoolean("asked", false) &&
            !home.shouldShowRequestPermissionRationale(COARSE);
        new Glass.Builder(home).setTitle("Weather location")
            .setMessage("Use your approximate location to get the forecast from Open-Meteo when you open Widgets.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton(blocked ? "App permissions" : "Continue", (dialog, which) -> {
                if (blocked) {
                    home.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", home.getPackageName(), null)));
                } else {
                    home.requestPermissions(new String[]{COARSE}, REQUEST_PERMISSION);
                }
            }).show();
    }

    void permissionResult(int[] results) {
        if (results.length == 0) return;
        preferences.edit().putBoolean("asked", true).apply();
        if (results[0] == PackageManager.PERMISSION_GRANTED) {
            leave();
            Style.toast(home, "Weather will use your approximate location");
        }
    }

    void sync(boolean visible, boolean focused, List<HomeStore.Stack> stacks) {
        if (!visible || !screenAvailable()) {
            leave();
            return;
        }
        if (!focused || visited || !hasWeather(stacks)) return;
        visited = true;
        if (!allowed() || locations == null || !locations.isLocationEnabled()) {
            publish(null);
            main.postDelayed(renew, REFRESH_MS);
            return;
        }
        findLocation();
    }

    private boolean screenAvailable() {
        return power != null && power.isInteractive() && keyguard != null && !keyguard.isKeyguardLocked();
    }

    private boolean hasWeather(List<HomeStore.Stack> stacks) {
        for (HomeStore.Stack stack : stacks) {
            if (stack.page != 0) continue;
            for (int id : stack.ids) {
                AppWidgetProviderInfo info = widgets.getAppWidgetInfo(id);
                if (info != null && PROVIDER.equals(info.provider.getClassName()) &&
                    PACKAGE.equals(info.provider.getPackageName())) return true;
            }
        }
        return false;
    }

    private void findLocation() {
        Log.i(TAG, "Widgets location acquisition started");
        Attempt attempt = new Attempt();
        request = attempt;
        List<String> providers = new ArrayList<>(2);
        Location recent = null;
        for (String provider : new String[]{"fused", LocationManager.NETWORK_PROVIDER}) {
            try {
                if (!locations.isProviderEnabled(provider)) continue;
                providers.add(provider);
                Location cached = locations.getLastKnownLocation(provider);
                if (usable(cached) && (recent == null ||
                    cached.getElapsedRealtimeNanos() > recent.getElapsedRealtimeNanos())) recent = cached;
            } catch (IllegalArgumentException | SecurityException unavailable) {
                // Provider state can change while the launcher is visible.
            }
        }
        if (recent != null) {
            Log.i(TAG, "Fresh approximate fix from platform cache");
            finish(attempt, recent);
            return;
        }
        for (String provider : providers) {
            CancellationSignal source = new CancellationSignal();
            attempt.sources.add(source);
            try {
                locations.getCurrentLocation(provider, source, home.getMainExecutor(), location -> {
                    if (request != attempt) return;
                    if (usable(location)) {
                        Log.i(TAG, "Fresh approximate fix from provider");
                        finish(attempt, location);
                    } else {
                        attempt.sources.remove(source);
                        if (attempt.sources.isEmpty()) finish(attempt, null);
                    }
                });
            } catch (IllegalArgumentException | SecurityException unavailable) {
                attempt.sources.remove(source);
            }
        }
        if (attempt.sources.isEmpty()) finish(attempt, null);
        else main.postDelayed(attempt.expire, FIX_TIMEOUT_MS);
    }

    private void finish(Attempt attempt, Location location) {
        if (request != attempt) return;
        cancel();
        if (!visited || !screenAvailable()) return;
        Location fresh = allowed() && usable(location) ? location : null;
        if (fresh == null) Log.i(TAG, "No fresh approximate fix while Widgets was visible");
        publish(fresh);
        main.postDelayed(renew, fresh != null ? REFRESH_MS : retryDelay);
        retryDelay = fresh != null ? FIRST_RETRY_MS : Math.min(REFRESH_MS, retryDelay * 2);
    }

    private boolean usable(Location location) {
        if (location == null) return false;
        long age = SystemClock.elapsedRealtime() - location.getElapsedRealtimeNanos() / 1_000_000L;
        return age >= 0 && age <= MAX_FIX_AGE_MS && Double.isFinite(location.getLatitude())
            && Double.isFinite(location.getLongitude()) && Math.abs(location.getLatitude()) <= 90
            && Math.abs(location.getLongitude()) <= 180;
    }

    private void cancel() {
        Attempt attempt = request;
        if (attempt == null) return;
        request = null;
        main.removeCallbacks(attempt.expire);
        for (CancellationSignal source : attempt.sources) source.cancel();
    }

    void leave() {
        if (request != null) Log.i(TAG, "Widgets location canceled before a fix");
        visited = false;
        main.removeCallbacks(renew);
        retryDelay = FIRST_RETRY_MS;
        cancel();
    }

    static int cell(double degrees) {
        return (int)Math.round(degrees * 20);
    }

    private void publish(Location location) {
        if (home.getPackageManager().checkSignatures(home.getPackageName(), PACKAGE)
            != PackageManager.SIGNATURE_MATCH) {
            Log.i(TAG, "Weather location receiver signature unavailable");
            return;
        }
        lastSample = Math.max(SystemClock.elapsedRealtime(), lastSample + 1);
        Intent intent = new Intent(Companion.PACKAGE + ".WEATHER_LOCATION")
            .setComponent(new ComponentName(PACKAGE, PACKAGE + ".LauncherActionReceiver"))
            .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            .putExtra("requestedAtElapsedMs", lastSample);
        if (location != null) {
            intent.putExtra("latitudeCell", cell(location.getLatitude()))
                .putExtra("longitudeCell", cell(location.getLongitude()))
                .putExtra("fixAtElapsedMs", location.getElapsedRealtimeNanos() / 1_000_000L);
        }
        home.sendBroadcast(intent);
        Log.i(TAG, location == null ? "Weather location sent without a fix" : "Weather location sent with an approximate fix");
    }
}
