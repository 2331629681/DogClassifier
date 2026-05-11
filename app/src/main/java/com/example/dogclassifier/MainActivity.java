package com.example.dogclassifier;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.ImageProxy;
import androidx.camera.core.Preview;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ImageFormat;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.YuvImage;
import android.graphics.drawable.GradientDrawable;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;
import org.pytorch.IValue;
import org.pytorch.LiteModuleLoader;
import org.pytorch.Module;
import org.pytorch.Tensor;
import org.pytorch.torchvision.TensorImageUtils;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

public class MainActivity extends AppCompatActivity {

    private PreviewView viewFinder;
    private TextView tvResult, tvStatus;
    private Button btnRecord, btnRecognize, btnGallery;

    private Module module;
    private Map<String, float[]> classPrototypes = new HashMap<>();
    private Map<String, Integer> classSampleCounts = new HashMap<>();
    private Set<String> userAddedLabels = new HashSet<>();

    // 🏆 优化 1：阈值收紧至 0.80，彻底过滤黑猫和桌子！
    private final float RECOGNITION_THRESHOLD = 0.80f;
    private final String CUSTOM_MEMORY_FILE = "user_memory_v_final.json";

    private final AtomicBoolean isRecordingMode = new AtomicBoolean(false);
    private final AtomicBoolean isRecognizingMode = new AtomicBoolean(false);

    private ExecutorService analysisExecutor = Executors.newSingleThreadExecutor();
    private ActivityResultLauncher<Intent> galleryLauncher;

    private final ActivityResultLauncher<String> requestPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), isGranted -> {
                if (isGranted) { startSystem(); }
                else { Toast.makeText(this, "需相机权限才能运行", Toast.LENGTH_SHORT).show(); }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        viewFinder = findViewById(R.id.viewFinder);
        tvResult = findViewById(R.id.tvResult);
        tvStatus = findViewById(R.id.tvStatus);
        btnRecord = findViewById(R.id.btnRecord);
        btnRecognize = findViewById(R.id.btnRecognize);
        btnGallery = findViewById(R.id.btnGallery);

        // 🏆 优化 3：界面字体与背景美化（动态生成半透明黑底圆角框）
        beautifyTextViews();

        // 🏆 优化 2：纯代码注入科技感“扫描准星”（无需改XML）
        addTechViewfinderOverlay();

        // 🏆 修复相册逻辑：完美拦截摄像头覆盖问题
        galleryLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                result -> {
                    if (result.getResultCode() == RESULT_OK && result.getData() != null) {
                        Uri imageUri = result.getData().getData();
                        Bitmap bitmap = getBitmapFromUri(imageUri);
                        if (bitmap != null) {
                            boolean wasRecording = isRecordingMode.get();
                            isRecognizingMode.set(false); // 强制关闭摄像头识别干扰
                            isRecordingMode.set(false);
                            tvResult.setText("✅ 正在分析相册图片...");
                            analysisExecutor.execute(() -> processGalleryBitmap(bitmap, wasRecording));
                        }
                    }
                }
        );

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startSystem();
        } else {
            requestPermissionLauncher.launch(Manifest.permission.CAMERA);
        }

        btnRecord.setOnClickListener(v -> {
            isRecognizingMode.set(false);
            isRecordingMode.set(true);
            tvResult.setText("🎯 请对准目标或选择相册...");
        });

        btnRecognize.setOnClickListener(v -> {
            isRecordingMode.set(false);
            isRecognizingMode.set(true);
            tvResult.setText("⚡ 实时识别已开启");
        });

        btnGallery.setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI);
            galleryLauncher.launch(intent);
        });
    }

    // ==========================================
    // 🎨 UI 美化方法大集合
    // ==========================================
    private void beautifyTextViews() {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xB3000000); // 70% 透明度的纯黑背景
        bg.setCornerRadius(30f); // 圆角拉满

        tvResult.setBackground(bg);
        tvResult.setTextColor(0xFF00FF00); // 极客绿
        tvResult.setPadding(50, 30, 50, 30);
        tvResult.setTextSize(16f);

        GradientDrawable statusBg = new GradientDrawable();
        statusBg.setColor(0x80000000); // 50% 透明度
        statusBg.setCornerRadius(20f);
        tvStatus.setBackground(statusBg);
        tvStatus.setTextColor(0xFFFFFFFF);
        tvStatus.setPadding(30, 15, 30, 15);
    }

    private void addTechViewfinderOverlay() {
        View overlay = new View(this) {
            Paint paint = new Paint();
            {
                paint.setColor(0xCC00FF00); // 半透明荧光绿
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(12f);
                paint.setStrokeCap(Paint.Cap.ROUND);
            }
            @Override
            protected void onDraw(Canvas canvas) {
                super.onDraw(canvas);
                int cx = getWidth() / 2;
                int cy = getHeight() / 2;
                int r = 380; // 准星边框大小（匹配 224x224 裁剪区比例）
                int len = 80; // 四个角的线段长度

                // 绘制四个科幻感边角
                // 左上
                canvas.drawLine(cx - r, cy - r, cx - r + len, cy - r, paint);
                canvas.drawLine(cx - r, cy - r, cx - r, cy - r + len, paint);
                // 右上
                canvas.drawLine(cx + r, cy - r, cx + r - len, cy - r, paint);
                canvas.drawLine(cx + r, cy - r, cx + r, cy - r + len, paint);
                // 左下
                canvas.drawLine(cx - r, cy + r, cx - r + len, cy + r, paint);
                canvas.drawLine(cx - r, cy + r, cx - r, cy + r - len, paint);
                // 右下
                canvas.drawLine(cx + r, cy + r, cx + r - len, cy + r, paint);
                canvas.drawLine(cx + r, cy + r, cx + r, cy + r - len, paint);
            }
        };
        // 强行盖在屏幕最上层
        addContentView(overlay, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }
    // ==========================================

    private void startSystem() {
        try {
            String modelPath = assetFilePath(this, "feature_extractor_android_v_final.ptl");
            module = LiteModuleLoader.load(modelPath);
            loadPretrainedMemory();
            loadUserCustomMemory();
            startCamera();
        } catch (IOException e) {
            runOnUiThread(() -> tvStatus.setText("❌ 系统初始化失败: 模型或底库丢失"));
        } catch (Exception e) {
            final String errorMsg = e.toString();
            runOnUiThread(() -> tvStatus.setText("❌ 致命异常: " + errorMsg));
            e.printStackTrace();
        }
    }

    // 🏆 相册专属处理逻辑：彻底解决冲突
    private void processGalleryBitmap(Bitmap originalBitmap, boolean wantToRecord) {
        long startTime = System.currentTimeMillis();
        Bitmap squaredBitmap = centerCropAndScale(originalBitmap, 224);

        final Tensor inputTensor = TensorImageUtils.bitmapToFloat32Tensor(squaredBitmap,
                TensorImageUtils.TORCHVISION_NORM_MEAN_RGB, TensorImageUtils.TORCHVISION_NORM_STD_RGB);
        float[] rawFeat = module.forward(IValue.from(inputTensor)).toTensor().getDataAsFloatArray();
        final float[] feat = normalize(rawFeat);

        if (wantToRecord) {
            Bitmap previewBitmap = squaredBitmap.copy(Bitmap.Config.ARGB_8888, false);
            runOnUiThread(() -> showNamingDialog(feat, previewBitmap));
            originalBitmap.recycle();
            squaredBitmap.recycle();
            return;
        }

        float minDist = Float.MAX_VALUE;
        String label = "未知";
        for (Map.Entry<String, float[]> entry : classPrototypes.entrySet()) {
            float d = calculateDistance(feat, entry.getValue());
            if (d < minDist) { minDist = d; label = entry.getKey(); }
        }

        long inferenceTime = System.currentTimeMillis() - startTime;
        final String res = (minDist > RECOGNITION_THRESHOLD) ? "非已知目标" : "狗品种: " + label;
        final String info = String.format("特征距离: %.2f\n计算耗时: %dms", minDist, inferenceTime);

        Bitmap previewBitmap = squaredBitmap.copy(Bitmap.Config.ARGB_8888, false);

        // 弹出精美的相册分析报告
        runOnUiThread(() -> {
            android.widget.LinearLayout layout = new android.widget.LinearLayout(this);
            layout.setOrientation(android.widget.LinearLayout.VERTICAL);
            layout.setPadding(50, 40, 50, 20);

            android.widget.ImageView imageView = new android.widget.ImageView(this);
            imageView.setLayoutParams(new android.widget.LinearLayout.LayoutParams(500, 500));
            imageView.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
            imageView.setImageBitmap(previewBitmap);
            layout.addView(imageView);

            TextView tv = new TextView(this);
            tv.setText(res + "\n" + info);
            tv.setTextSize(18f);
            tv.setGravity(android.view.Gravity.CENTER);
            tv.setPadding(0, 30, 0, 0);
            tv.setTextColor(android.graphics.Color.DKGRAY);
            layout.addView(tv);

            new AlertDialog.Builder(this)
                    .setTitle("🖼️ 识别报告")
                    .setView(layout)
                    .setCancelable(false)
                    .setPositiveButton("完成", (d, w) -> {
                        tvResult.setText("等待操作...");
                    })
                    .show();
        });

        originalBitmap.recycle();
        squaredBitmap.recycle();
    }

    private void processSingleBitmap(Bitmap bitmap) {
        long startTime = System.currentTimeMillis();

        Bitmap squaredBitmap = centerCropAndScale(bitmap, 224);
        final Tensor inputTensor = TensorImageUtils.bitmapToFloat32Tensor(squaredBitmap,
                TensorImageUtils.TORCHVISION_NORM_MEAN_RGB, TensorImageUtils.TORCHVISION_NORM_STD_RGB);
        float[] rawFeat = module.forward(IValue.from(inputTensor)).toTensor().getDataAsFloatArray();
        final float[] feat = normalize(rawFeat);

        long inferenceTime = System.currentTimeMillis() - startTime;
        float fps = 1000.0f / (inferenceTime == 0 ? 1 : inferenceTime);
        final String performanceMetrics = String.format("耗时: %dms | FPS: %.1f", inferenceTime, fps);

        if (isRecordingMode.compareAndSet(true, false)) {
            Bitmap previewBitmap = squaredBitmap.copy(Bitmap.Config.ARGB_8888, false);
            runOnUiThread(() -> showNamingDialog(feat, previewBitmap));
            bitmap.recycle();
            squaredBitmap.recycle();
            return;
        }

        if (isRecognizingMode.get()) {
            float minDist = Float.MAX_VALUE;
            String label = "未知";
            for (Map.Entry<String, float[]> entry : classPrototypes.entrySet()) {
                float d = calculateDistance(feat, entry.getValue());
                if (d < minDist) { minDist = d; label = entry.getKey(); }
            }
            final String res = (minDist > RECOGNITION_THRESHOLD) ? "🚫 非已知目标" : "✨ 识别: " + label;
            final String distStr = "距离: " + String.format("%.2f", minDist);

            runOnUiThread(() -> tvResult.setText(res + "\n" + distStr + "\n" + performanceMetrics));
        }

        bitmap.recycle();
        squaredBitmap.recycle();
    }

    private float[] normalize(float[] v) {
        float n = 0;
        for (float f : v) n += f * f;
        n = (float) Math.sqrt(n) + 1e-6f;
        float[] res = new float[v.length];
        for (int i = 0; i < v.length; i++) res[i] = v[i] / n;
        return res;
    }

    private void updatePrototype(String label, float[] feat) {
        if (!classPrototypes.containsKey(label)) {
            classPrototypes.put(label, feat);
            classSampleCounts.put(label, 1);
        } else {
            float[] proto = classPrototypes.get(label);
            int count = classSampleCounts.get(label);
            for (int i = 0; i < feat.length; i++) proto[i] = (proto[i] * count + feat[i]) / (count + 1);
            classPrototypes.put(label, normalize(proto));
            classSampleCounts.put(label, count + 1);
        }
        userAddedLabels.add(label);
        analysisExecutor.execute(this::saveUserCustomMemory);
        runOnUiThread(() -> tvStatus.setText("库大小: " + classPrototypes.size()));
    }

    private void showNamingDialog(float[] feat, Bitmap capturedImg) {
        android.widget.LinearLayout layout = new android.widget.LinearLayout(this);
        layout.setOrientation(android.widget.LinearLayout.VERTICAL);
        layout.setPadding(50, 20, 50, 20);

        android.widget.ImageView imageView = new android.widget.ImageView(this);
        imageView.setLayoutParams(new android.widget.LinearLayout.LayoutParams(400, 400));
        imageView.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
        imageView.setImageBitmap(capturedImg);
        imageView.setPadding(0, 0, 0, 20);
        layout.addView(imageView);

        EditText input = new EditText(this);
        input.setHint("输入标签名 (如: Husky)");
        layout.addView(input);

        new AlertDialog.Builder(this)
                .setTitle("📸 确认录入样本")
                .setView(layout)
                .setCancelable(false)
                .setPositiveButton("记住它", (d, w) -> {
                    String s = input.getText().toString().trim();
                    if (!s.isEmpty()) updatePrototype(s, feat);
                })
                .setNegativeButton("取消", (d, w) -> tvResult.setText("已取消"))
                .show();
    }

    private float calculateDistance(float[] v1, float[] v2) {
        float sum = 0;
        for (int i = 0; i < v1.length; i++) sum += Math.pow(v1[i] - v2[i], 2);
        return (float) Math.sqrt(sum);
    }

    private void saveUserCustomMemory() {
        try {
            JSONObject json = new JSONObject();
            for (String l : userAddedLabels) {
                JSONArray arr = new JSONArray();
                float[] f = classPrototypes.get(l);
                if (f != null) { for (float val : f) arr.put((double)val); json.put(l, arr); }
            }
            FileOutputStream fos = openFileOutput(CUSTOM_MEMORY_FILE, Context.MODE_PRIVATE);
            fos.write(json.toString().getBytes());
            fos.close();
        } catch (Exception e) { e.printStackTrace(); }
    }

    private void loadUserCustomMemory() {
        File file = new File(getFilesDir(), CUSTOM_MEMORY_FILE);
        if (!file.exists()) return;
        try (FileInputStream fis = openFileInput(CUSTOM_MEMORY_FILE)) {
            byte[] data = new byte[(int) file.length()];
            fis.read(data);
            JSONObject json = new JSONObject(new String(data));
            JSONArray keys = json.names();
            if (keys != null) {
                for (int i = 0; i < keys.length(); i++) {
                    String name = keys.getString(i);
                    JSONArray arr = json.getJSONArray(name);
                    float[] feat = new float[arr.length()];
                    for (int j = 0; j < arr.length(); j++) feat[j] = (float) arr.getDouble(j);
                    classPrototypes.put(name, feat);
                    classSampleCounts.put(name, 1);
                    userAddedLabels.add(name);
                }
            }
        } catch (Exception e) { e.printStackTrace(); }
    }

    private Bitmap getBitmapFromUri(Uri uri) {
        try (InputStream is = getContentResolver().openInputStream(uri)) {
            Bitmap bm = BitmapFactory.decodeStream(is);
            ExifInterface exif = new ExifInterface(getContentResolver().openInputStream(uri));
            int rot = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
            Matrix m = new Matrix();
            if (rot == ExifInterface.ORIENTATION_ROTATE_90) m.postRotate(90);
            else if (rot == ExifInterface.ORIENTATION_ROTATE_180) m.postRotate(180);
            else if (rot == ExifInterface.ORIENTATION_ROTATE_270) m.postRotate(270);
            return Bitmap.createBitmap(bm, 0, 0, bm.getWidth(), bm.getHeight(), m, true);
        } catch (Exception e) { return null; }
    }

    private Bitmap centerCropAndScale(Bitmap original, int targetSize) {
        int w = original.getWidth(); int h = original.getHeight();
        int resizeS = 256; int newW, newH;
        if (w < h) { newW = resizeS; newH = (int) (h * ((float) resizeS / w)); }
        else { newH = resizeS; newW = (int) (w * ((float) resizeS / h)); }

        Bitmap resized = Bitmap.createScaledBitmap(original, newW, newH, true);
        Bitmap finalBitmap = Bitmap.createBitmap(resized, (newW - targetSize) / 2, (newH - targetSize) / 2, targetSize, targetSize);

        if (resized != original && resized != finalBitmap) { resized.recycle(); }
        return finalBitmap;
    }

    private void startCamera() {
        ProcessCameraProvider.getInstance(this).addListener(() -> {
            try {
                ProcessCameraProvider cp = ProcessCameraProvider.getInstance(this).get();
                Preview p = new Preview.Builder().build();
                p.setSurfaceProvider(viewFinder.getSurfaceProvider());
                ImageAnalysis ia = new ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build();
                ia.setAnalyzer(analysisExecutor, image -> {
                    if (!isRecordingMode.get() && !isRecognizingMode.get()) { image.close(); return; }
                    Bitmap b = toBitmap(image);
                    image.close();
                    if (b != null) processSingleBitmap(b);
                });
                cp.unbindAll(); cp.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, p, ia);
            } catch (Exception e) { e.printStackTrace(); }
        }, ContextCompat.getMainExecutor(this));
    }

    private void loadPretrainedMemory() throws Exception {
        try (InputStream is = getAssets().open("dog_memory.json")) {
            BufferedReader r = new BufferedReader(new InputStreamReader(is, "UTF-8"));
            StringBuilder sb = new StringBuilder(); String l;
            while ((l = r.readLine()) != null) sb.append(l);
            JSONObject json = new JSONObject(sb.toString());
            JSONArray names = json.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    String name = names.getString(i);
                    JSONArray arr = json.getJSONArray(name);
                    float[] feat = new float[arr.length()];
                    for (int j = 0; j < arr.length(); j++) feat[j] = (float) arr.getDouble(j);
                    classPrototypes.put(name, feat);
                    classSampleCounts.put(name, 1);
                }
            }
        }
    }

    private Bitmap toBitmap(ImageProxy image) {
        int width = image.getWidth();
        int height = image.getHeight();
        int ySize = width * height;
        int uvSize = width * height / 4;
        byte[] nv21 = new byte[ySize + uvSize * 2];

        ByteBuffer yBuffer = image.getPlanes()[0].getBuffer();
        ByteBuffer uBuffer = image.getPlanes()[1].getBuffer();
        ByteBuffer vBuffer = image.getPlanes()[2].getBuffer();

        int rowStrideY = image.getPlanes()[0].getRowStride();
        int rowStrideUV = image.getPlanes()[1].getRowStride();
        int pixelStrideUV = image.getPlanes()[1].getPixelStride();

        int pos = 0;
        if (rowStrideY == width) {
            yBuffer.get(nv21, 0, ySize);
            pos += ySize;
        } else {
            int yBufferPos = 0;
            for (int row = 0; row < height; row++) {
                yBuffer.position(yBufferPos);
                yBuffer.get(nv21, pos, width);
                pos += width;
                yBufferPos += rowStrideY;
            }
        }

        int uvHeight = height / 2;
        int uvWidth = width / 2;
        for (int row = 0; row < uvHeight; row++) {
            int vPos = row * rowStrideUV;
            int uPos = row * rowStrideUV;
            for (int col = 0; col < uvWidth; col++) {
                nv21[pos++] = vBuffer.get(vPos);
                nv21[pos++] = uBuffer.get(uPos);
                vPos += pixelStrideUV;
                uPos += pixelStrideUV;
            }
        }

        YuvImage yuvImage = new YuvImage(nv21, ImageFormat.NV21, width, height, null);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        yuvImage.compressToJpeg(new Rect(0, 0, width, height), 100, out);
        byte[] imageBytes = out.toByteArray();
        Bitmap bitmap = BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.length);

        int rotation = image.getImageInfo() != null ? image.getImageInfo().getRotationDegrees() : 0;
        Matrix m = new Matrix();
        m.postRotate(rotation);
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), m, true);
    }

    private String assetFilePath(Context context, String assetName) throws IOException {
        File f = new File(context.getFilesDir(), assetName);
        if (f.exists() && f.length() > 0) return f.getAbsolutePath();
        try (InputStream is = context.getAssets().open(assetName); FileOutputStream os = new FileOutputStream(f)) {
            byte[] buf = new byte[4096]; int r;
            while ((r = is.read(buf)) != -1) os.write(buf, 0, r);
            return f.getAbsolutePath();
        }
    }
}