package com.aimvox.pro;

import android.Manifest;
import android.app.AlertDialog;
import android.content.ContentValues;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.media.MediaPlayer;
import android.media.MediaRecorder;
import android.media.audiofx.NoiseSuppressor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.text.InputType;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.ViewFlipper;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import be.tarsos.dsp.AudioEvent;
import be.tarsos.dsp.PitchShifter;
import be.tarsos.dsp.io.TarsosDSPAudioFormat;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Locale;

public class MainActivity extends AppCompatActivity {
    private static final int SAMPLE_RATE = 22050;
    private static final int BUFFER_SIZE = 2048;
    private static final int OVERLAP = 1536;

    private boolean isRunning = false;
    private boolean isRecording = false;
    private float pitchFactor = 0.90f;
    private float wetMix = 0.85f;
    private float noiseGateThreshold = 0.012f;
    private int currentPreset = 0;

    private Uri lastSavedUri = null;
    private File lastSavedFile = null;
    private final ArrayList<String> savedNames = new ArrayList<>();
    private final ArrayList<Uri> savedUris = new ArrayList<>();
    private ArrayAdapter<String> listAdapter;

    private TextView statusText, timerText, pointsBadge, accountPointsText, pitchLabel, mixLabel, gateLabel;
    private ProgressBar levelMeter;
    private Button btnRecordCircle, btnLive, btnPlayLast, btnShareLast;
    private SeekBar pitchSeek, mixSeek, gateSeek;
    private final Button[] presetBtns = new Button[8];
    private ViewFlipper viewFlipper;
    private SharedPreferences prefs;

    private final Handler timerHandler = new Handler(Looper.getMainLooper());
    private int elapsedSeconds = 0;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        prefs = getSharedPreferences("AimvoxStudioPrefs", MODE_PRIVATE);
        checkPinLock();

        initViews();
        setupPresets();
        setupNavigation();
        updatePointsUI();

        ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.RECORD_AUDIO}, 101);
    }

    private void checkPinLock() {
        String savedPin = prefs.getString("app_pin", "");
        if (!savedPin.isEmpty()) {
            EditText input = new EditText(this);
            input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
            new AlertDialog.Builder(this)
                    .setTitle("تطبيق محمي برمز PIN")
                    .setMessage("أدخل رمز الأمان لفتح الاستوديو:")
                    .setView(input)
                    .setCancelable(false)
                    .setPositiveButton("دخول", (d, w) -> {
                        if (!input.getText().toString().equals(savedPin)) {
                            Toast.makeText(this, "رمز خاطئ!", Toast.LENGTH_SHORT).show();
                            finish();
                        }
                    }).show();
        }
    }
    private void initViews() {
        statusText = findViewById(R.id.statusText);
        timerText = findViewById(R.id.timerText);
        pointsBadge = findViewById(R.id.pointsBadge);
        accountPointsText = findViewById(R.id.accountPointsText);
        levelMeter = findViewById(R.id.levelMeter);
        btnRecordCircle = findViewById(R.id.btnRecordCircle);
        btnLive = findViewById(R.id.btnLive);
        btnPlayLast = findViewById(R.id.btnPlayLast);
        btnShareLast = findViewById(R.id.btnShareLast);
        pitchLabel = findViewById(R.id.pitchLabel);
        mixLabel = findViewById(R.id.mixLabel);
        gateLabel = findViewById(R.id.gateLabel);
        pitchSeek = findViewById(R.id.pitchSeek);
        mixSeek = findViewById(R.id.mixSeek);
        gateSeek = findViewById(R.id.gateSeek);
        viewFlipper = findViewById(R.id.viewFlipper);

        ListView recordingsList = findViewById(R.id.recordingsList);
        listAdapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, savedNames);
        recordingsList.setAdapter(listAdapter);
        recordingsList.setOnItemClickListener((parent, view, position, id) -> playUri(savedUris.get(position)));

        findViewById(R.id.btnClearAll).setOnClickListener(v -> clearAllRecordings());

        pitchSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int p, boolean fromUser) {
                if (fromUser) {
                    pitchFactor = 0.60f + (p / 120.0f);
                    pitchLabel.setText(String.format(Locale.US, "درجة تغيير النبرة (Pitch): %.2f", pitchFactor));
                }
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        });

        mixSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int p, boolean fromUser) {
                wetMix = p / 100.0f;
                mixLabel.setText("نسبة التأثير مع صوتك (Mix): " + p + "%");
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        });

        gateSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int p, boolean fromUser) {
                noiseGateThreshold = (p / 100.0f) * 0.045f;
                gateLabel.setText("عازل الضوضاء (Noise Gate): " + p + "%");
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        });

        btnRecordCircle.setOnClickListener(v -> {
            if (!isRunning) startAudioEngine(true);
            else stopAudioEngine();
        });

        btnLive.setOnClickListener(v -> {
            if (!isRunning) startAudioEngine(false);
            else stopAudioEngine();
        });

        btnPlayLast.setOnClickListener(v -> playUri(lastSavedUri));
        btnShareLast.setOnClickListener(v -> shareLastAudio());
    }

    private void setupPresets() {
        int[] ids = {R.id.p0, R.id.p1, R.id.p2, R.id.p3, R.id.p4, R.id.p5, R.id.p6, R.id.p7};
        float[] pitches = {0.90f, 0.72f, 0.80f, 0.95f, 1.32f, 0.85f, 0.98f, 0.88f};
        int[] mixes = {85, 95, 90, 95, 95, 85, 95, 80};

        for (int i = 0; i < 8; i++) {
            final int idx = i;
            presetBtns[i] = findViewById(ids[i]);
            presetBtns[i].setOnClickListener(v -> {
                currentPreset = idx;
                for (int j = 0; j < 8; j++) {
                    presetBtns[j].setBackgroundColor(j == idx ? 0xFF10B981 : 0xFF131A26);
                    presetBtns[j].setTextColor(j == idx ? 0xFF0B0F17 : 0xFFF8FAFC);
                }
                pitchFactor = pitches[idx];
                pitchSeek.setProgress((int) ((pitchFactor - 0.60f) * 120));
                pitchLabel.setText(String.format(Locale.US, "درجة تغيير النبرة (Pitch): %.2f", pitchFactor));
                mixSeek.setProgress(mixes[idx]);
                wetMix = mixes[idx] / 100.0f;
                mixLabel.setText("نسبة التأثير مع صوتك (Mix): " + mixes[idx] + "%");
            });
        }
    }

    private void setupNavigation() {
        Button t1 = findViewById(R.id.tabStudio);
        Button t2 = findViewById(R.id.tabLibrary);
        Button t3 = findViewById(R.id.tabAccount);

        t1.setOnClickListener(v -> { viewFlipper.setDisplayedChild(0); highlightTab(t1, t2, t3); });
        t2.setOnClickListener(v -> { viewFlipper.setDisplayedChild(1); highlightTab(t2, t1, t3); });
        t3.setOnClickListener(v -> { viewFlipper.setDisplayedChild(2); highlightTab(t3, t1, t2); });

        findViewById(R.id.btnDailyBonus).setOnClickListener(v -> {
            int pts = prefs.getInt("user_points", 100) + 25;
            prefs.edit().putInt("user_points", pts).apply();
            updatePointsUI();
            Toast.makeText(this, "تمت إضافة +25 نقطة مجانية!", Toast.LENGTH_SHORT).show();
        });

        findViewById(R.id.btnUpgradePro).setOnClickListener(v -> {
            prefs.edit().putBoolean("is_pro", true).apply();
            Toast.makeText(this, "تم تفعيل باقة PRO بنجاح!", Toast.LENGTH_LONG).show();
        });

        findViewById(R.id.btnSavePin).setOnClickListener(v -> {
            String pin = ((EditText) findViewById(R.id.pinInput)).getText().toString();
            if (pin.length() == 4) {
                prefs.edit().putString("app_pin", pin).apply();
                Toast.makeText(this, "تم تفعيل قفل الأمان بنجاح!", Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, "أدخل 4 أرقام صحيحة", Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void highlightTab(Button active, Button o1, Button o2) {
        active.setBackgroundColor(0xFF10B981); active.setTextColor(0xFF0B0F17);
        o1.setBackgroundColor(0xFF0F1520); o1.setTextColor(0xFF94A3B8);
        o2.setBackgroundColor(0xFF0F1520); o2.setTextColor(0xFF94A3B8);
    }

    private void updatePointsUI() {
        int pts = prefs.getInt("user_points", 100);
        pointsBadge.setText(pts + " نقطة");
        accountPointsText.setText("رصيدك الحالي: " + pts + " نقطة مجانية");
    }
    private void startAudioEngine(boolean recordMode) {
        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.RECORD_AUDIO}, 101);
            return;
        }
        isRunning = true;
        isRecording = recordMode;
        elapsedSeconds = 0;

        btnRecordCircle.setText(recordMode ? "إيقاف\nوحفظ" : "بدء\nالتسجيل");
        btnLive.setText(!recordMode ? "إيقاف البث" : "بث مباشر");
        statusText.setText(recordMode ? "جاري التسجيل السريع بدون تقطيع..." : "بث مباشر للسماعة...");

        timerHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (isRunning) {
                    elapsedSeconds++;
                    timerText.setText(String.format(Locale.US, "%02d:%02d", elapsedSeconds / 60, elapsedSeconds % 60));
                    timerHandler.postDelayed(this, 1000);
                }
            }
        }, 1000);

        new Thread(() -> {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO);
            int minBuf = Math.max(BUFFER_SIZE * 4, AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT));
            AudioRecord recorder = new AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, minBuf * 2);

            if (NoiseSuppressor.isAvailable()) {
                NoiseSuppressor.create(recorder.getAudioSessionId()).setEnabled(true);
            }

            AudioTrack player = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                    .setAudioFormat(new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(SAMPLE_RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setBufferSizeInBytes(minBuf * 2)
                    .build();

            TarsosDSPAudioFormat format = new TarsosDSPAudioFormat(SAMPLE_RATE, 16, 1, true, false);
            PitchShifter shifter = new PitchShifter(pitchFactor, SAMPLE_RATE, BUFFER_SIZE, OVERLAP);

            ByteArrayOutputStream wavData = new ByteArrayOutputStream();
            short[] inBuf = new short[BUFFER_SIZE];
            float[] dryBuf = new float[BUFFER_SIZE];
            float[] wetBuf = new float[BUFFER_SIZE];
            short[] outBuf = new short[BUFFER_SIZE];
            float[] echoDelay = new float[4410];
            int echoIdx = 0;
            float lpState = 0f, hpState = 0f, prevIn = 0f, lastPitch = pitchFactor;
            double modPhase = 0.0;

            recorder.startRecording();
            if (!recordMode) player.play();

            while (isRunning) {
                int read = recorder.read(inBuf, 0, BUFFER_SIZE);
                if (read == BUFFER_SIZE) {
                    if (Math.abs(lastPitch - pitchFactor) > 0.01f) {
                        shifter.setPitchShiftFactor(pitchFactor);
                        lastPitch = pitchFactor;
                    }

                    double sumSq = 0;
                    for (int i = 0; i < BUFFER_SIZE; i++) {
                        float norm = inBuf[i] / 32768.0f;
                        sumSq += norm * norm;
                        dryBuf[i] = norm;
                        wetBuf[i] = norm;
                    }
                    float rms = (float) Math.sqrt(sumSq / BUFFER_SIZE);
                    int level = Math.min(100, (int) (rms * 500));
                    runOnUiThread(() -> levelMeter.setProgress(level));

                    if (rms < noiseGateThreshold) {
                        for (int i = 0; i < BUFFER_SIZE; i++) {
                            outBuf[i] = 0;
                            if (recordMode) { wavData.write(0); wavData.write(0); }
                        }
                        if (!recordMode) player.write(outBuf, 0, BUFFER_SIZE);
                        continue;
                    }

                    AudioEvent event = new AudioEvent(format);
                    event.setFloatBuffer(wetBuf);
                    shifter.process(event);
                    float[] shifted = event.getFloatBuffer();

                    for (int i = 0; i < BUFFER_SIZE; i++) {
                        float wet = shifted[i];

                        if (currentPreset == 0) {
                            lpState = lpState + 0.40f * (wet - lpState);
                            wet = wet * 0.65f + lpState * 0.65f;
                        } else if (currentPreset == 1) {
                            lpState = lpState + 0.30f * (wet - lpState);
                            wet = lpState * 1.45f;
                        } else if (currentPreset == 2) {
                            lpState = lpState + 0.22f * (wet - lpState);
                            wet = lpState * 1.50f;
                        } else if (currentPreset == 3) {
                            hpState = 0.78f * (hpState + wet - prevIn);
                            prevIn = wet;
                            wet = Math.max(-0.40f, Math.min(0.40f, hpState * 2.2f));
                        } else if (currentPreset == 4) {
                            hpState = 0.88f * (hpState + wet - prevIn);
                            prevIn = wet;
                            wet = hpState * 1.3f;
                        } else if (currentPreset == 5) {
                            wet = (float) (wet * (0.65 + 0.35 * Math.sin(modPhase)));
                            modPhase += 0.25;
                        } else if (currentPreset == 6) {
                            hpState = 0.72f * (hpState + wet - prevIn);
                            prevIn = wet;
                            lpState = lpState + 0.28f * (hpState - lpState);
                            wet = lpState * 1.9f;
                        } else if (currentPreset == 7) {
                            float delayed = echoDelay[echoIdx];
                            echoDelay[echoIdx] = wet + delayed * 0.42f;
                            echoIdx = (echoIdx + 1) % echoDelay.length;
                            wet = wet + delayed * 0.55f;
                        }

                        float finalSample = (dryBuf[i] * (1.0f - wetMix)) + (wet * wetMix);
                        float scaled = finalSample * 32768.0f * 1.35f;
                        if (scaled > 32767f) scaled = 32767f;
                        if (scaled < -32768f) scaled = -32768f;
                        outBuf[i] = (short) scaled;

                        if (recordMode) {
                            wavData.write(outBuf[i] & 0xff);
                            wavData.write((outBuf[i] >> 8) & 0xff);
                        }
                    }
                    if (!recordMode) player.write(outBuf, 0, BUFFER_SIZE);
                }
            }

            recorder.stop();
            recorder.release();
            player.stop();
            player.release();

            if (recordMode) {
                saveWavToDevice(wavData.toByteArray());
            }
        }).start();
    }
    private void stopAudioEngine() {
        isRunning = false;
        isRecording = false;
        levelMeter.setProgress(0);
        btnRecordCircle.setText("بدء\nالتسجيل");
        btnLive.setText("بث مباشر");
        statusText.setText("متوقف");
    }

    private void clearAllRecordings() {
        for (Uri u : savedUris) {
            try { getContentResolver().delete(u, null, null); } catch (Exception ignored) {}
        }
        savedNames.clear();
        savedUris.clear();
        listAdapter.notifyDataSetChanged();
        lastSavedUri = null;
        btnPlayLast.setEnabled(false);
        btnShareLast.setEnabled(false);
        Toast.makeText(this, "تم مسح جميع التسجيلات وتفريغ المساحة!", Toast.LENGTH_SHORT).show();
    }

    private void saveWavToDevice(byte[] pcmData) {
        String fileName = "Aimvox_" + System.currentTimeMillis() + ".wav";
        byte[] header = createWavHeader(pcmData.length, SAMPLE_RATE, 1, 16);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ContentValues values = new ContentValues();
                values.put(MediaStore.Audio.Media.DISPLAY_NAME, fileName);
                values.put(MediaStore.Audio.Media.MIME_TYPE, "audio/wav");
                values.put(MediaStore.Audio.Media.RELATIVE_PATH, Environment.DIRECTORY_MUSIC + "/AimvoxStudio");
                lastSavedUri = getContentResolver().insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values);
                if (lastSavedUri != null) {
                    try (OutputStream out = getContentResolver().openOutputStream(lastSavedUri)) {
                        out.write(header);
                        out.write(pcmData);
                    }
                }
            } else {
                File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), "AimvoxStudio");
                if (!dir.exists()) dir.mkdirs();
                lastSavedFile = new File(dir, fileName);
                try (FileOutputStream out = new FileOutputStream(lastSavedFile)) {
                    out.write(header);
                    out.write(pcmData);
                }
                lastSavedUri = Uri.fromFile(lastSavedFile);
            }
            runOnUiThread(() -> {
                btnPlayLast.setEnabled(true);
                btnShareLast.setEnabled(true);
                savedNames.add(0, fileName);
                savedUris.add(0, lastSavedUri);
                listAdapter.notifyDataSetChanged();
                statusText.setText("تم الحفظ بنقاء تام في Music/AimvoxStudio!");
                Toast.makeText(this, "تم حفظ التسجيل بنجاح!", Toast.LENGTH_SHORT).show();
            });
        } catch (Exception e) {
            runOnUiThread(() -> Toast.makeText(this, "خطأ في الحفظ: " + e.getMessage(), Toast.LENGTH_LONG).show());
        }
    }

    private void playUri(Uri uri) {
        if (uri == null) return;
        try {
            MediaPlayer mp = new MediaPlayer();
            mp.setDataSource(this, uri);
            mp.prepare();
            mp.start();
            Toast.makeText(this, "جاري التشغيل...", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, "تعذر تشغيل الملف", Toast.LENGTH_SHORT).show();
        }
    }

    private void shareLastAudio() {
        if (lastSavedUri == null) return;
        Intent share = new Intent(Intent.ACTION_SEND);
        share.setType("audio/wav");
        share.putExtra(Intent.EXTRA_STREAM, lastSavedUri);
        share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivity(Intent.createChooser(share, "مشاركة التسجيل عبر:"));
    }

    private byte[] createWavHeader(int totalAudioLen, int sampleRate, int channels, int bitsPerSample) {
        int totalDataLen = totalAudioLen + 36;
        int byteRate = sampleRate * channels * bitsPerSample / 8;
        byte[] header = new byte[44];
        header[0] = 'R'; header[1] = 'I'; header[2] = 'F'; header[3] = 'F';
        header[4] = (byte) (totalDataLen & 0xff);
        header[5] = (byte) ((totalDataLen >> 8) & 0xff);
        header[6] = (byte) ((totalDataLen >> 16) & 0xff);
        header[7] = (byte) ((totalDataLen >> 24) & 0xff);
        header[8] = 'W'; header[9] = 'A'; header[10] = 'V'; header[11] = 'E';
        header[12] = 'f'; header[13] = 'm'; header[14] = 't'; header[15] = ' ';
        header[16] = 16; header[17] = 0; header[18] = 0; header[19] = 0;
        header[20] = 1; header[21] = 0;
        header[22] = (byte) channels; header[23] = 0;
        header[24] = (byte) (sampleRate & 0xff);
        header[25] = (byte) ((sampleRate >> 8) & 0xff);
        header[26] = (byte) ((sampleRate >> 16) & 0xff);
        header[27] = (byte) ((sampleRate >> 24) & 0xff);
        header[28] = (byte) (byteRate & 0xff);
        header[29] = (byte) ((byteRate >> 8) & 0xff);
        header[30] = (byte) ((byteRate >> 16) & 0xff);
        header[31] = (byte) ((byteRate >> 24) & 0xff);
        header[32] = (byte) (channels * bitsPerSample / 8); header[33] = 0;
        header[34] = (byte) bitsPerSample; header[35] = 0;
        header[36] = 'd'; header[37] = 'a'; header[38] = 't'; header[39] = 'a';
        header[40] = (byte) (totalAudioLen & 0xff);
        header[41] = (byte) ((totalAudioLen >> 8) & 0xff);
        header[42] = (byte) ((totalAudioLen >> 16) & 0xff);
        header[43] = (byte) ((totalAudioLen >> 24) & 0xff);
        return header;
    }
}
