package studio.deepsink.study;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.ImageFormat;
import android.graphics.Rect;
import android.hardware.camera2.*;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.net.Uri;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Size;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/** Native preview and full-resolution JPEG capture, with no external camera confirmation page. */
@SuppressWarnings("deprecation")
final class NativePhotoCamera implements SurfaceHolder.Callback {
    interface Listener {
        void ready(boolean front, boolean flash, float maxZoom);
        void captured(boolean front);
        void failed(String message);
    }
    private final Context context;
    private final SurfaceView preview;
    private final Uri output;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final HandlerThread thread = new HandlerThread("deepmilk-camera");
    private final Handler camera;
    private volatile int generation;
    private volatile boolean wanted, front;
    private boolean opening, hasFlash, firstFrame;
    private int stage, afMode, sensorRotation, flashMode;
    private float zoom = 1, maxZoom = 1;
    private volatile float desiredZoom = 1;
    private float zoomStart, zoomEnd;
    private long zoomStarted;
    private Rect sensor;
    private CameraDevice device;
    private CameraCaptureSession session;
    private CaptureRequest.Builder request;
    private ImageReader reader;
    private Size previewBuffer;
    private Runnable openSurface;
    private final Runnable captureTimeout = () -> fail(generation, "拍摄超时，请重试");
    private final Runnable focusTimeout = this::takeStill;
    private final Runnable previewTimeout = () -> fail(generation, "相机取景未就绪，请重试");
    private final Runnable zoomFrame = this::advanceZoom;

    NativePhotoCamera(Context context, SurfaceView preview, Uri output, Listener listener) {
        this.context = context;
        this.preview = preview;
        this.output = output;
        this.listener = listener;
        thread.start();
        camera = new Handler(thread.getLooper());
        preview.getHolder().addCallback(this);
    }

    void start() {
        if (wanted) return;
        wanted = true;
        int token = ++generation;
        camera.post(() -> open(token));
    }

    void stop() {
        wanted = false;
        openSurface = null;
        ++generation;
        camera.post(this::closeResources);
    }

    void destroy() {
        preview.getHolder().removeCallback(this);
        stop();
        thread.quitSafely();
    }

    void switchLens() { front = !front; desiredZoom = 1; stop(); start(); }
    void flash(int mode) { camera.post(() -> { flashMode = mode; repeat(); }); }
    void zoom(float value) {
        desiredZoom = value;
        camera.post(() -> {
            camera.removeCallbacks(zoomFrame);
            zoom = Math.max(1, Math.min(value, maxZoom));
            repeat();
        });
    }

    void zoomSmooth(float value) {
        desiredZoom = value;
        camera.post(() -> {
            camera.removeCallbacks(zoomFrame);
            zoomStart = zoom;
            zoomEnd = Math.max(1, Math.min(value, maxZoom));
            zoomStarted = SystemClock.uptimeMillis();
            advanceZoom();
        });
    }

    private void advanceZoom() {
        if (!wanted || session == null || stage != 0) return;
        float progress = Math.min(1, (SystemClock.uptimeMillis() - zoomStarted) / 180f);
        // Interpolate magnification, rather than animating a screenshot of the finder.
        float eased = progress * progress * (3 - 2 * progress);
        zoom = (float) Math.exp(Math.log(zoomStart) + (Math.log(zoomEnd) - Math.log(zoomStart)) * eased);
        repeat();
        if (progress < 1 && wanted) camera.postDelayed(zoomFrame, 16);
    }

    void capture() {
        camera.post(() -> {
            if (session == null || request == null || !wanted || stage != 0) return;
            camera.removeCallbacks(zoomFrame);
            zoom = Math.max(1, Math.min(desiredZoom, maxZoom));
            settings(request);
            stage = 1;
            camera.postDelayed(captureTimeout, 10_000);
            if (afMode == CaptureRequest.CONTROL_AF_MODE_OFF) { takeStill(); return; }
            try {
                request.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_START);
                session.capture(request.build(), results(generation), camera);
                request.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_IDLE);
                camera.postDelayed(focusTimeout, 1500);
            } catch (CameraAccessException | IllegalStateException failure) { fail(generation, AppLanguage.text("无法拍照，请重试")); }
        });
    }

    @SuppressLint("MissingPermission")
    private void open(int token) {
        if (!wanted || token != generation || opening || device != null || !preview.getHolder().getSurface().isValid()) return;
        if (context.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return;
        try {
            CameraManager manager = context.getSystemService(CameraManager.class);
            String id = null;
            for (String candidate : manager.getCameraIdList()) {
                Integer facing = manager.getCameraCharacteristics(candidate).get(CameraCharacteristics.LENS_FACING);
                if (facing != null && facing == (front ? CameraCharacteristics.LENS_FACING_FRONT : CameraCharacteristics.LENS_FACING_BACK)) {
                    id = candidate; break;
                }
            }
            if (id == null) { front = !front; throw new IOException(AppLanguage.text("此设备没有对应的摄像头")); }
            CameraCharacteristics info = manager.getCameraCharacteristics(id);
            StreamConfigurationMap map = info.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            if (map == null) throw new IOException(AppLanguage.text("相机不支持照片拍摄"));
            Size jpeg = jpegSize(map.getOutputSizes(ImageFormat.JPEG));
            Size buffer = previewSize(map.getOutputSizes(SurfaceHolder.class), jpeg,
                    Math.max(preview.getWidth(), preview.getHeight()), Math.min(preview.getWidth(), preview.getHeight()));
            previewBuffer = buffer;
            Integer rotation = info.get(CameraCharacteristics.SENSOR_ORIENTATION);
            sensorRotation = rotation == null ? 90 : rotation;
            hasFlash = Boolean.TRUE.equals(info.get(CameraCharacteristics.FLASH_INFO_AVAILABLE));
            Float maximum = info.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM);
            maxZoom = maximum == null ? 1 : Math.max(1, maximum);
            zoom = Math.max(1, Math.min(desiredZoom, maxZoom));
            sensor = info.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE);
            int[] modes = info.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES);
            afMode = contains(modes, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                    ? CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
                    : contains(modes, CaptureRequest.CONTROL_AF_MODE_AUTO) ? CaptureRequest.CONTROL_AF_MODE_AUTO : CaptureRequest.CONTROL_AF_MODE_OFF;
            reader = ImageReader.newInstance(jpeg.getWidth(), jpeg.getHeight(), ImageFormat.JPEG, 2);
            reader.setOnImageAvailableListener(source -> saveImage(source, token), camera);
            opening = true;
            camera.postDelayed(() -> {
                if (token == generation && opening) fail(token, AppLanguage.text("相机取景未就绪，请重试"));
            }, 3000);
            String cameraId = id;
            main.post(() -> {
                if (token != generation || !wanted) return;
                openSurface = () -> camera.post(() -> {
                    if (token != generation || !wanted) return;
                    try {
                        manager.openCamera(cameraId, new CameraDevice.StateCallback() {
                            @Override public void onOpened(CameraDevice opened) {
                                if (token != generation || !wanted) { opened.close(); return; }
                                opening = false;
                                device = opened;
                                configure(token);
                            }
                            @Override public void onDisconnected(CameraDevice opened) {
                                opened.close(); fail(token, AppLanguage.text("相机已断开，请重试"));
                            }
                            @Override public void onError(CameraDevice opened, int error) {
                                opened.close(); fail(token, AppLanguage.text("无法打开相机，请检查相机占用情况"));
                            }
                        }, camera);
                    } catch (CameraAccessException | SecurityException | IllegalArgumentException failure) {
                        fail(token, AppLanguage.text("无法打开相机，请重试"));
                    }
                });
                preview.getHolder().setFixedSize(buffer.getWidth(), buffer.getHeight());
                scalePreview();
                openSurfaceWhenReady();
            });
        } catch (Exception failure) {
            fail(token, failure instanceof IOException ? failure.getMessage() : AppLanguage.text("无法打开相机，请重试"));
        }
    }

    private void configure(int token) {
        try {
            request = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
            request.addTarget(preview.getHolder().getSurface());
            device.createCaptureSession(List.of(preview.getHolder().getSurface(), reader.getSurface()),
                    new CameraCaptureSession.StateCallback() {
                        @Override public void onConfigured(CameraCaptureSession configured) {
                            if (token != generation || !wanted) { configured.close(); return; }
                            session = configured;
                            firstFrame = false;
                            camera.postDelayed(previewTimeout, 3000);
                            repeat();
                        }
                        @Override public void onConfigureFailed(CameraCaptureSession failed) { fail(token, AppLanguage.text("无法启动取景，请重试")); }
                    }, camera);
        } catch (CameraAccessException | IllegalStateException | IllegalArgumentException failure) { fail(token, AppLanguage.text("无法启动取景，请重试")); }
    }

    private void settings(CaptureRequest.Builder builder) {
        builder.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO);
        builder.set(CaptureRequest.CONTROL_AF_MODE, afMode);
        builder.set(CaptureRequest.CONTROL_AE_MODE, !hasFlash || flashMode == 0 ? CaptureRequest.CONTROL_AE_MODE_ON
                : flashMode == 1 ? CaptureRequest.CONTROL_AE_MODE_ON_AUTO_FLASH : CaptureRequest.CONTROL_AE_MODE_ON_ALWAYS_FLASH);
        if (sensor != null) {
            int width = Math.round(sensor.width() / zoom), height = Math.round(sensor.height() / zoom);
            int x = sensor.left + (sensor.width() - width) / 2, y = sensor.top + (sensor.height() - height) / 2;
            builder.set(CaptureRequest.SCALER_CROP_REGION, new Rect(x, y, x + width, y + height));
        }
    }

    private void repeat() {
        if (session == null || request == null || stage != 0) return;
        try { settings(request); session.setRepeatingRequest(request.build(), results(generation), camera); }
        catch (CameraAccessException | IllegalStateException | IllegalArgumentException failure) { fail(generation, AppLanguage.text("相机预览失败，请重试")); }
    }

    private CameraCaptureSession.CaptureCallback results(int token) {
        return new CameraCaptureSession.CaptureCallback() {
            @Override public void onCaptureCompleted(CameraCaptureSession session, CaptureRequest request, TotalCaptureResult result) {
                if (token != generation || !wanted) return;
                if (!firstFrame) {
                    firstFrame = true;
                    camera.removeCallbacks(previewTimeout);
                    main.post(() -> { if (token == generation && wanted) listener.ready(front, hasFlash, maxZoom); });
                }
                process(result);
            }
            @Override public void onCaptureProgressed(CameraCaptureSession session, CaptureRequest request, CaptureResult result) { process(result); }
            private void process(CaptureResult result) {
                if (token != generation || stage == 0 || stage == 4) return;
                Integer ae = result.get(CaptureResult.CONTROL_AE_STATE);
                if (stage == 1) {
                    Integer af = result.get(CaptureResult.CONTROL_AF_STATE);
                    if (af != null && af != CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED && af != CaptureResult.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED) return;
                    if (ae == null || ae == CaptureResult.CONTROL_AE_STATE_CONVERGED || ae == CaptureResult.CONTROL_AE_STATE_LOCKED) takeStill();
                    else try {
                        stage = 2;
                        request().set(CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER, CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER_START);
                        NativePhotoCamera.this.session.capture(request().build(), this, camera);
                        request().set(CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER, CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER_IDLE);
                    } catch (CameraAccessException | IllegalStateException failure) { takeStill(); }
                } else if (stage == 2 && (ae == null || ae == CaptureResult.CONTROL_AE_STATE_PRECAPTURE || ae == CaptureResult.CONTROL_AE_STATE_FLASH_REQUIRED)) stage = 3;
                else if (stage == 3 && (ae == null || ae != CaptureResult.CONTROL_AE_STATE_PRECAPTURE)) takeStill();
            }
        };
    }

    private CaptureRequest.Builder request() { return request; }

    private void takeStill() {
        if (!wanted || session == null || device == null || reader == null || stage == 0 || stage == 4) return;
        stage = 4;
        camera.removeCallbacks(focusTimeout);
        camera.removeCallbacks(previewTimeout);
        camera.removeCallbacks(zoomFrame);
        try {
            CaptureRequest.Builder still = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE);
            still.addTarget(reader.getSurface());
            settings(still);
            int display = preview.getDisplay() == null ? 0 : preview.getDisplay().getRotation() * 90;
            still.set(CaptureRequest.JPEG_ORIENTATION, jpegRotation(sensorRotation, display, front));
            still.set(CaptureRequest.JPEG_QUALITY, (byte) 95);
            session.stopRepeating();
            int token = generation;
            session.capture(still.build(), new CameraCaptureSession.CaptureCallback() {
                @Override public void onCaptureFailed(CameraCaptureSession session, CaptureRequest request, CaptureFailure failure) { fail(token, AppLanguage.text("拍摄失败，请重试")); }
            }, camera);
        } catch (CameraAccessException | IllegalStateException | IllegalArgumentException failure) { fail(generation, AppLanguage.text("拍摄失败，请重试")); }
    }

    private void saveImage(ImageReader source, int token) {
        try (Image image = source.acquireNextImage()) {
            if (image == null || token != generation || !wanted) return;
            ByteBuffer data = image.getPlanes()[0].getBuffer();
            try (OutputStream stream = context.getContentResolver().openOutputStream(output, "wt")) {
                if (stream == null) throw new IOException();
                byte[] bytes = new byte[32 * 1024];
                while (data.hasRemaining()) { int count = Math.min(bytes.length, data.remaining()); data.get(bytes, 0, count); stream.write(bytes, 0, count); }
            }
            camera.removeCallbacks(captureTimeout);
            boolean mirrored = front;
            main.post(() -> { if (token == generation && wanted) listener.captured(mirrored); });
        } catch (IOException | RuntimeException failure) { fail(token, AppLanguage.text("无法保存照片，请重试")); }
    }

    private void fail(int token, String message) {
        if (token != generation || !wanted) return;
        wanted = false;
        closeResources();
        main.post(() -> { if (token == generation) listener.failed(message); });
    }

    private void closeResources() {
        camera.removeCallbacks(captureTimeout);
        camera.removeCallbacks(focusTimeout);
        camera.removeCallbacks(previewTimeout);
        camera.removeCallbacks(zoomFrame);
        if (session != null) { session.close(); session = null; }
        if (device != null) { device.close(); device = null; }
        if (reader != null) { reader.close(); reader = null; }
        request = null;
        stage = 0;
        opening = false;
        firstFrame = false;
    }

    @Override public void surfaceCreated(SurfaceHolder holder) { if (wanted) { int token = generation; camera.post(() -> open(token)); } }
    @Override public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
        scalePreview();
        openSurfaceWhenReady();
        if (wanted) { int token = generation; camera.post(() -> open(token)); }
    }
    @Override public void surfaceDestroyed(SurfaceHolder holder) { openSurface = null; ++generation; camera.post(this::closeResources); }

    private void openSurfaceWhenReady() {
        if (openSurface == null || previewBuffer == null) return;
        Rect frame = preview.getHolder().getSurfaceFrame();
        if (frame.width() != previewBuffer.getWidth() || frame.height() != previewBuffer.getHeight()) return;
        Runnable ready = openSurface;
        openSurface = null;
        ready.run();
    }

    private void scalePreview() {
        if (previewBuffer == null || preview.getWidth() == 0 || preview.getHeight() == 0) return;
        int display = preview.getDisplay() == null ? 0 : preview.getDisplay().getRotation() * 90;
        int rotation = (sensorRotation - display * (front ? 1 : -1) + 360) % 360;
        float[] scale = previewScale(previewBuffer, rotation, preview.getWidth(), preview.getHeight());
        preview.setScaleX(scale[0]);
        preview.setScaleY(scale[1]);
    }

    static float[] previewScale(Size buffer, int rotation, int width, int height) {
        float x = (float) width / (rotation % 180 == 0 ? buffer.getWidth() : buffer.getHeight());
        float y = (float) height / (rotation % 180 == 0 ? buffer.getHeight() : buffer.getWidth());
        float fit = Math.min(x, y);
        return new float[]{fit / x, fit / y};
    }

    static int jpegRotation(int sensor, int display, boolean front) { return (sensor + (front ? display : -display) + 360) % 360; }
    private static boolean contains(int[] modes, int value) { if (modes != null) for (int mode : modes) if (mode == value) return true; return false; }
    private static long pixels(Size size) { return (long) size.getWidth() * size.getHeight(); }
    static Size jpegSize(Size[] sizes) throws IOException {
        if (sizes == null || sizes.length == 0) throw new IOException(AppLanguage.text("此相机不支持 JPEG 照片"));
        Size[] ratio = Arrays.stream(sizes).filter(size -> Math.abs((double) size.getWidth() / size.getHeight() - 4d / 3) < .02).toArray(Size[]::new);
        Size[] pool = ratio.length == 0 ? sizes : ratio;
        return Arrays.stream(pool).filter(size -> pixels(size) <= 16_000_000).max(Comparator.comparingLong(NativePhotoCamera::pixels))
                .orElseGet(() -> Arrays.stream(pool).min(Comparator.comparingLong(NativePhotoCamera::pixels)).orElse(pool[0]));
    }
    static Size previewSize(Size[] sizes, Size jpeg, int maxWidth, int maxHeight) throws IOException {
        if (sizes == null || sizes.length == 0) throw new IOException(AppLanguage.text("此相机不支持取景预览"));
        Size[] pool = Arrays.stream(sizes).filter(size -> Math.abs((double) size.getWidth() / size.getHeight() - (double) jpeg.getWidth() / jpeg.getHeight()) < .02).toArray(Size[]::new);
        if (pool.length == 0) throw new IOException(AppLanguage.text("此相机没有匹配照片比例的取景模式"));
        return Arrays.stream(pool).filter(size -> size.getWidth() <= Math.min(1920, maxWidth)
                && size.getHeight() <= Math.min(1080, maxHeight)).max(Comparator.comparingLong(NativePhotoCamera::pixels))
                .orElseGet(() -> Arrays.stream(pool).min(Comparator.comparingLong(NativePhotoCamera::pixels)).orElse(pool[0]));
    }
}
