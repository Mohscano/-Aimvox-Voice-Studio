package com.aimvox.pro;

import android.Manifest;
import android.content.ContentValues;
import android.content.pm.PackageManager;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.media.MediaPlayer;
import android.media.MediaRecorder;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.widget.Button;
import android.widget.RadioGroup;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;

public class MainActivity extends AppCompatActivity {
    private static final int SAMPLE_RATE = 22050;
    private boolean isRunning = false;
    private boolean isRecording = false;
    private float pitchFactor = 0.78f;
    private int currentMode = 0;
    private Uri lastSavedUri = null;
    private File lastSavedFile = null;

    private TextView statusText, pitchLabel;
    private Button btnLive, btnRecord, btnPlayLast;
    private SeekBar pitchSeek;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        statusText = findViewById(R.id.statusText);
        pitchLabel = findViewById(R.id.pitchLabel);
        btnLive = findViewById(R.id.btnLive);
        btnRecord = findViewById(R.id.btnRecord);
        btnPlayLast = findViewById(R.id.btnPlayLast);
        pitchSeek = findViewById(R.id.pitchSeek);
        RadioGroup modeGroup = findViewById(R.id.modeGroup);

        ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.RECORD_AUDIO}, 101);

        modeGroup.setOnCheckedChangeListener((group, checkedId) -> {
            if (checkedId == R.id.modeMask) { currentMode = 0; setPitchUI(0.78f); }
            else if (checkedId == R.id.modeDeep) { currentMode = 1; setPitchUI(0.65f); }
            else if (checkedId == R.id.modeChipmunk) { currentMode = 2; setPitchUI(1.35f); }
            else if (checkedId == R.id.modeRobot) { currentMode = 3; setPitchUI(0.88f); }
        });

        pitchSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser) {
                    pitchFactor = 0.50f + (progress / 100.0f);
                    pitchLabel.setText(String.format("درجة تغيير طبقة الصوت (Pitch): %.2f", pitchFactor));
                }
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });

        btnLive.setOnClickListener(v -> {
            if (!isRunning) startAudioEngine(false);
            else stopAudioEngine();
        });

        btnRecord.setOnClickListener(v -> {
            if (!isRunning) startAudioEngine(true);
            else stopAudioEngine();
        });

        btnPlayLast.setOnClickListener(v -> playLastRecording());
    }

    private void setPitchUI(float val) {
        pitchFactor = val;
        pitchSeek.setProgress((int) ((val - 0.50f) * 100));
        pitchLabel.setText(String.format("درجة تغيير طبقة الصوت (Pitch): %.2f", pitchFactor));
    }

    private void startAudioEngine(boolean recordMode) {
        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.RECORD_AUDIO}, 101);
            return;
        }
        isRunning = true;
        isRecording = recordMode;
        btnLive.setEnabled(!recordMode);
        btnRecord.setText(recordMode ? "إيقاف وحفظ التسجيل الآن" : "بدء تسجيل وحفظ ملف صوتي (WAV)");
        btnLive.setText(!recordMode ? "إيقاف الصوت المباشر" : "تشغيل الصوت المباشر (سماعة)");
        statusText.setText(recordMode ? "الحالة: جاري التسجيل وتغيير الصوت..." : "الحالة: بث مباشر للسماعة...");

        new Thread(() -> {
            int minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            AudioRecord recorder = new AudioRecord(MediaRecorder.AudioSource.UNPROCESSED, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, minBuf * 2);
            AudioTrack player = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                    .setAudioFormat(new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(SAMPLE_RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setBufferSizeInBytes(minBuf * 2)
                    .build();

            ByteArrayOutputStream wavData = new ByteArrayOutputStream();
            short[] inBuf = new short[minBuf];
            short[] outBuf = new short[minBuf];
            float lowpassPrev = 0f;
            double robotPhase = 0.0;

            recorder.startRecording();
            if (!recordMode) player.play();

            while (isRunning) {
                int read = recorder.read(inBuf, 0, inBuf.length);
                if (read > 0) {
                    for (int i = 0; i < read; i++) {
                        int srcIdx = (int) (i * pitchFactor) % read;
                        float sample = inBuf[srcIdx];

                        if (currentMode == 0) {
                            lowpassPrev = lowpassPrev + 0.25f * (sample - lowpassPrev);
                            sample = lowpassPrev * 1.4f;
                        } else if (currentMode == 3) {
                            sample = (float) (sample * Math.sin(robotPhase));
                            robotPhase += 0.18;
                        }

                        if (sample > 32767) sample = 32767;
                        if (sample < -32768) sample = -32768;
                        outBuf[i] = (short) sample;

                        if (recordMode) {
                            wavData.write(outBuf[i] & 0xff);
                            wavData.write((outBuf[i] >> 8) & 0xff);
                        }
                    }
                    if (!recordMode) player.write(outBuf, 0, read);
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
        btnLive.setEnabled(true);
        btnLive.setText("تشغيل الصوت المباشر (سماعة)");
        btnRecord.setText("بدء تسجيل وحفظ ملف صوتي (WAV)");
        statusText.setText("الحالة: متوقف");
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
            }
            runOnUiThread(() -> {
                btnPlayLast.setEnabled(true);
                statusText.setText("تم الحفظ في مجلد Music/AimvoxStudio!");
                Toast.makeText(this, "تم حفظ التسجيل بنجاح في مجلد الموسيقى!", Toast.LENGTH_LONG).show();
            });
        } catch (Exception e) {
            runOnUiThread(() -> Toast.makeText(this, "خطأ في الحفظ: " + e.getMessage(), Toast.LENGTH_LONG).show());
        }
    }

    private void playLastRecording() {
        try {
            MediaPlayer mp = new MediaPlayer();
            if (lastSavedUri != null) mp.setDataSource(this, lastSavedUri);
            else if (lastSavedFile != null) mp.setDataSource(lastSavedFile.getAbsolutePath());
            mp.prepare();
            mp.start();
            Toast.makeText(this, "جاري تشغيل التسجيل المعدّل...", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, "تعذر التشغيل", Toast.LENGTH_SHORT).show();
        }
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
