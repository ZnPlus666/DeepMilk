package studio.deepsink.study;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.Address;
import android.location.Geocoder;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import java.io.IOException;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/** Foreground-only approximate location; only a region/city label is retained. */
@SuppressWarnings("deprecation")
final class UserLocation {
    private final Context context;
    private final ProfileStore profile;
    private final Consumer<String> notice;
    private final Runnable changed;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService addresses = Executors.newSingleThreadExecutor();
    private LocationManager manager;
    private CancellationSignal cancellation;
    private LocationListener listener;
    private Runnable timeout;
    private volatile int generation;
    private boolean busy, announce;

    UserLocation(Context context, ProfileStore profile, Consumer<String> notice, Runnable changed) {
        this.context = context.getApplicationContext();
        this.profile = profile;
        this.notice = notice;
        this.changed = changed;
        manager = this.context.getSystemService(LocationManager.class);
    }

    static boolean hasPermission(Context context) {
        return context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    @SuppressLint("MissingPermission")
    void refresh(boolean force) {
        if (profile.locationMode() != ProfileStore.LocationMode.AUTO) return;
        if (!hasPermission(context)) { profile.clearAutomaticLocation(); return; }
        if (!force && (busy || !profile.automaticLocation().isEmpty())) return;
        cancel();
        busy = true;
        announce = force;
        int token = generation;
        timeout = () -> finish(token, "");
        main.postDelayed(timeout, 10_000);
        try {
            if (manager == null) { finish(token, ""); return; }
            String provider = null;
            for (String candidate : new String[]{"fused", LocationManager.NETWORK_PROVIDER}) {
                if (manager.getAllProviders().contains(candidate) && manager.isProviderEnabled(candidate)) {
                    provider = candidate;
                    break;
                }
            }
            if (provider == null) { finish(token, ""); return; }
            Location cached = manager.getLastKnownLocation(provider);
            if (cached != null && System.currentTimeMillis() - cached.getTime() >= 0
                    && System.currentTimeMillis() - cached.getTime() < 120_000) {
                resolve(token, cached);
            } else if (Build.VERSION.SDK_INT >= 30) {
                cancellation = new CancellationSignal();
                manager.getCurrentLocation(provider, cancellation, task -> main.post(task), point -> resolve(token, point));
            } else {
                listener = new LocationListener() {
                    @Override public void onLocationChanged(Location point) { resolve(token, point); }
                    @Override public void onStatusChanged(String provider, int status, Bundle extras) {}
                    @Override public void onProviderEnabled(String provider) {}
                    @Override public void onProviderDisabled(String provider) { finish(token, ""); }
                };
                manager.requestSingleUpdate(provider, listener, Looper.getMainLooper());
            }
        } catch (SecurityException | IllegalArgumentException | IllegalStateException unavailable) {
            finish(token, "");
        }
    }

    private void resolve(int token, Location point) {
        if (token != generation || !busy) return;
        if (point == null || !Geocoder.isPresent()) { finish(token, ""); return; }
        Geocoder geocoder = new Geocoder(context, AppLanguage.locale());
        if (Build.VERSION.SDK_INT >= 33) {
            try {
                geocoder.getFromLocation(point.getLatitude(), point.getLongitude(), 1, new Geocoder.GeocodeListener() {
                    @Override public void onGeocode(List<Address> results) { main.post(() -> finish(token, label(results))); }
                    @Override public void onError(String error) { main.post(() -> finish(token, "")); }
                });
            } catch (IllegalArgumentException | IllegalStateException unavailable) { finish(token, ""); }
        } else addresses.execute(() -> {
            if (token != generation || Thread.currentThread().isInterrupted()) return;
            String label = "";
            try { label = label(geocoder.getFromLocation(point.getLatitude(), point.getLongitude(), 1)); }
            catch (IOException | IllegalArgumentException | IllegalStateException ignored) {}
            String result = label;
            main.post(() -> finish(token, result));
        });
    }

    static String label(List<Address> addresses) {
        if (addresses == null || addresses.isEmpty()) return "";
        Address address = addresses.get(0);
        LinkedHashSet<String> parts = new LinkedHashSet<>();
        for (String part : new String[]{address.getCountryName(), address.getAdminArea(), address.getLocality()}) {
            if (part != null && !part.trim().isEmpty()) parts.add(part.trim());
        }
        return LatestReminder.cleanLocation(String.join("，", parts));
    }

    private void finish(int token, String city) {
        if (token != generation || !busy) return;
        boolean report = announce;
        cancel();
        if (profile.locationMode() != ProfileStore.LocationMode.AUTO || !hasPermission(context)) return;
        if (city.isEmpty()) profile.clearAutomaticLocation();
        else profile.saveAutomaticLocation(city);
        changed.run();
        if (report) notice.accept(city.isEmpty() ? AppLanguage.text("暂未获取位置，可重试或选择自定义") : AppLanguage.text("位置已更新：") + city);
    }

    void cancel() {
        ++generation;
        busy = false;
        if (timeout != null) { main.removeCallbacks(timeout); timeout = null; }
        if (cancellation != null) { cancellation.cancel(); cancellation = null; }
        if (manager != null && listener != null) {
            try { manager.removeUpdates(listener); } catch (SecurityException | IllegalArgumentException ignored) {}
        }
        listener = null;
    }

    void close() { cancel(); addresses.shutdownNow(); }
}

