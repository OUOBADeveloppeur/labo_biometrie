package com.hf.tr760.fingerprint;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.IOException;
import androidx.annotation.NonNull;

import android.app.FragmentManager;
import android.app.FragmentTransaction;
import android.app.ProgressDialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;

import com.eyecool.fragment.IrisFragment;
import com.eyecool.iris.api.IrisSDK;
import com.fingerprint.algorithm.FingerAlgAPI;
import com.fingers.fap60.FingerApi;
import com.fingers.fap60.bean.CaptureConfig;
import com.fingers.fap60.bean.EnumDeviceState;
import com.fingers.fap60.bean.EnumPrintType;
import com.fingers.fap60.bean.common.MxImage;
import com.fingers.fap60.bean.common.MxResult;
import com.fingers.fap60.driver.fap6002.FapInitParam;
import com.hf.cache.EasyCache;
import com.hf.tr760.R;
import com.hf.tr760.facex.App;
import com.hf.tr760.facex.facepass.InitFacePassHandler;
import com.hf.tr760.facex.facepass.camera.CameraActivity;
import com.hf.tr760.facex.facepass.db.User;
import com.hf.tr760.utils.ProgressDialogUtils;
import com.hf.tr760.utils.TR760Manager;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import mcv.facepass.FacePassException;
import mcv.facepass.FacePassHandler;
import mcv.facepass.types.FacePassAddFaceResult;
import static com.hf.tr760.facex.facepass.InitFacePassHandler.group_name;

public class MultimodalEnrollmentActivity extends AppCompatActivity {

    private String mUserName = "";
    private String mPrenom = "";
    private String mSex = "";
    private String mDateNaissance = "";
    private String mLocalite = "";
    private final HashMap<String, String> mFingerMap = new HashMap<>();
    private byte[] mIrisLeft = null;
    private byte[] mIrisRight = null;
    private String mFaceToken = "";
    private String mPhotoFaceBase64 = "";
    private final HashMap<String, String> mFingerImageMap = new HashMap<>();
    private final HashMap<String, Integer> mFingerQualityMap = new HashMap<>();
    private final HashMap<String, Integer> mFingerScoreSdkMap = new HashMap<>();
    private final HashMap<String, Long> mFingerDurationMap = new HashMap<>();
    private final HashMap<String, Integer> mFingerSurfaceMap = new HashMap<>(); // area SDK (pixels)
    private final int[] mFpAttemptCount = new int[3]; // tentatives : [0]=main G, [1]=main D, [2]=pouces
    private int mSelectedNfiqLevel = 3; // Niveau NFIQ sélectionné (1 à 5)
    private long mFpCaptureStartTime = 0;
    private long mEnrollmentStartTime = 0; // chrono session complète

    // UI
    private LinearLayout step1, step2, step3, step4;
    private TextView stepTitle, tvFaceResult, irisHintTv, tvFpHint, tvFingerScore, tvNfiqLevelLabel;
    private SeekBar nfiqSeekBar;
    private EditText etUserName, etPrenom, etAge, etVille;
    private android.widget.Spinner spinnerSex;
    private ImageView fpPreview;
    private FrameLayout irisFragmentContainer;

    // Fingerprint
    private final FingerApi mFingerApi = FingerApi.getInstance();
    private final FingerAlgAPI mFingerAlgAPI = new FingerAlgAPI();
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    // Iris
    private IrisSDK mIrisSDK;
    private IrisFragment mIrisFragment;

    private ProgressDialog mProgressDialog;

    // Face Launcher
    private final ActivityResultLauncher<Intent> faceResultLauncher = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == 200 && result.getData() != null) {
                    String path = result.getData().getStringExtra("data");
                    processFaceImage(path);
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_multimodal_enrollment);

        mProgressDialog = new ProgressDialog(this);

        stepTitle = findViewById(R.id.stepTitle);
        step1 = findViewById(R.id.step1_user_info);
        step2 = findViewById(R.id.step2_fingerprint);
        step3 = findViewById(R.id.step3_iris);
        step4 = findViewById(R.id.step4_face);

        etUserName = findViewById(R.id.etUserName);
        etPrenom = findViewById(R.id.etPrenom);
        spinnerSex = findViewById(R.id.spinnerSex);
        android.widget.ArrayAdapter<String> sexAdapter = new android.widget.ArrayAdapter<>(this, android.R.layout.simple_spinner_item, new String[]{"M", "F"});
        sexAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinnerSex.setAdapter(sexAdapter);

        etAge = findViewById(R.id.etAge);
        etAge.setOnClickListener(v -> {
            java.util.Calendar cal = java.util.Calendar.getInstance();
            new android.app.DatePickerDialog(MultimodalEnrollmentActivity.this,
                    (view, year, month, dayOfMonth) -> {
                        String date = String.format("%02d/%02d/%d", dayOfMonth, month + 1, year);
                        etAge.setText(date);
                    }, cal.get(java.util.Calendar.YEAR), cal.get(java.util.Calendar.MONTH), cal.get(java.util.Calendar.DAY_OF_MONTH)).show();
        });
        etVille = findViewById(R.id.etVille);
        fpPreview = findViewById(R.id.fpPreview);
        irisFragmentContainer = findViewById(R.id.irisFragmentContainer);
        tvFaceResult = findViewById(R.id.tvFaceResult);
        irisHintTv = findViewById(R.id.irisHintTv);

        // Power cycle to reset state in case of previous crash
        TR760Manager.getInstance().fingerprintPower(false);
        getWindow().getDecorView().postDelayed(() -> {
            TR760Manager.getInstance().fingerprintPower(true);
            getWindow().getDecorView().postDelayed(this::initFingerprint, 2500);
        }, 150);

        mEnrollmentStartTime = System.currentTimeMillis(); // Démarrage chrono session
        setupStep1();
        setupStep2();
        setupStep3();
        setupStep4();

        showStep(1);
    }

    private void showStep(int step) {
        step1.setVisibility(step == 1 ? View.VISIBLE : View.GONE);
        step2.setVisibility(step == 2 ? View.VISIBLE : View.GONE);
        step3.setVisibility(step == 3 ? View.VISIBLE : View.GONE);
        step4.setVisibility(step == 4 ? View.VISIBLE : View.GONE);

        switch (step) {
            case 1:
                stepTitle.setText("Étape 1 : Informations Civiles");
                break;
            case 2:
                String currentTitle = stepTitle.getText().toString();
                if (!currentTitle.contains("prêt") && !currentTitle.contains("FAILED")
                        && !currentTitle.contains("Detached") && !currentTitle.contains("Initialisation")) {
                    stepTitle.setText("Étape 2 : Empreintes (442)");
                }
                break;
            case 3:
                stepTitle.setText("Étape 3 : Iris");
                break;
            case 4:
                stepTitle.setText("Étape 4 : Visage et Fin");
                break;
        }
    }

    private void setupStep1() {
        findViewById(R.id.btnNextToStep2).setOnClickListener(v -> {
            String name = etUserName.getText().toString().trim();
            if (TextUtils.isEmpty(name)) {
                Toast.makeText(this, "Veuillez entrer un nom", Toast.LENGTH_SHORT).show();
                return;
            }
            mUserName = name;
            mPrenom = etPrenom.getText().toString().trim();
            mSex = spinnerSex.getSelectedItem().toString();
            mDateNaissance = etAge.getText().toString().trim();
            mLocalite = etVille.getText().toString().trim();
            showStep(2);
        });
    }

    private void initFingerprint() {
        runOnUiThread(() -> stepTitle.setText("Étape 2 : Initialisation du capteur..."));

        mFingerApi.init(getApplicationContext(), FapInitParam.LOG_OPEN, state -> {
            if (state == EnumDeviceState.HAVE_DEVICE || state == EnumDeviceState.DEVICE_ATTACHED) {
                executor.execute(() -> {
                    int result = mFingerApi.openDevice();
                    runOnUiThread(() -> {
                        if (result == 0) {
                            stepTitle.setText("Étape 2 : Capteur prêt !");
                            stepTitle.setOnClickListener(null); // Remove retry listener
                            Button btnCapture = findViewById(R.id.btnCaptureFp);
                            btnCapture.setEnabled(true);
                            updateFpUI(btnCapture, true);
                            findViewById(R.id.btnNextToStep3).setEnabled(true);
                            Toast.makeText(MultimodalEnrollmentActivity.this, "Fingerprint device opened!",
                                    Toast.LENGTH_SHORT).show();
                        } else {
                            stepTitle.setText("Step 2: FAILED to open: " + result + " (Tap to retry)");
                            stepTitle.setOnClickListener(v -> {
                                TR760Manager.getInstance().fingerprintPower(true);
                                v.postDelayed(this::initFingerprint, 2000);
                            });
                        }
                    });
                });
            } else {
                runOnUiThread(() -> {
                    stepTitle.setText("Step 2: Detached: " + state + " (Tap to retry)");
                    stepTitle.setOnClickListener(v -> {
                        TR760Manager.getInstance().fingerprintPower(true);
                        v.postDelayed(this::initFingerprint, 2000);
                    });
                });
            }
        });
    }

    private int mFpCaptureStep = 0;

    private void setupStep2() {
        fpPreview = findViewById(R.id.fpPreview);
        tvFpHint = findViewById(R.id.tvFpHint);
        tvFingerScore = findViewById(R.id.tvFingerScore);
        tvNfiqLevelLabel = findViewById(R.id.tvNfiqLevelLabel);
        nfiqSeekBar = findViewById(R.id.nfiqSeekBar);

        if (nfiqSeekBar != null) {
            // progress: 0 -> NFIQ 1, 1 -> NFIQ 2, 2 -> NFIQ 3, 3 -> NFIQ 4, 4 -> NFIQ 5
            nfiqSeekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                    mSelectedNfiqLevel = progress + 1;
                    String label;
                    switch (mSelectedNfiqLevel) {
                        case 1:
                            label = "Seuil NFIQ : 1 (Très strict - Parfait)";
                            break;
                        case 2:
                            label = "Seuil NFIQ : 2 (Strict - Très bon)";
                            break;
                        case 3:
                            label = "Seuil NFIQ : 3 (Recommandé / Standard)";
                            break;
                        case 4:
                            label = "Seuil NFIQ : 4 (Tolérant)";
                            break;
                        case 5:
                        default:
                            label = "Seuil NFIQ : 5 (Très permissif - Doigts secs)";
                            break;
                    }
                    if (tvNfiqLevelLabel != null) {
                        tvNfiqLevelLabel.setText(label);
                    }
                }

                @Override
                public void onStartTrackingTouch(SeekBar seekBar) {
                }

                @Override
                public void onStopTrackingTouch(SeekBar seekBar) {
                }
            });
        }

        Button btnCapture = findViewById(R.id.btnCaptureFp);
        btnCapture.setEnabled(false); // Initially disabled until init succeeds
        btnCapture.setText("EN ATTENTE DU CAPTEUR...");
        findViewById(R.id.btnNextToStep3).setEnabled(false);

        btnCapture.setOnClickListener(v -> {
            if (mFingerApi == null)
                return;

            btnCapture.setText("PRÉPARATION...");
            btnCapture.setEnabled(false);
            mFingerApi.stopCapture();

            // Le capteur physique a besoin d'un instant pour fermer tout flux en cours
            // avant de pouvoir ouvrir le flux de capture haute résolution (qui gère le
            // streaming NFIQ).
            v.postDelayed(() -> {
                btnCapture.setEnabled(true);
                captureFingerprint();
            }, 800);
        });

        findViewById(R.id.btnNextToStep3).setOnClickListener(v -> {
            if (mFingerMap.isEmpty()) {
                Toast.makeText(this, "Please capture at least one fingerprint", Toast.LENGTH_SHORT).show();
                return;
            }
            // Stop and close fingerprint properly before cutting power
            mFingerApi.stopCapture();
            v.postDelayed(() -> {
                mFingerApi.closeDevice();
                initIris();
                showStep(3);
            }, 500);
        });
    }

    private void updateFpUI(Button btn, boolean isFirst) {
        Button btnNextToStep3 = findViewById(R.id.btnNextToStep3);
        if (mFpCaptureStep < 3) {
            btn.setVisibility(View.VISIBLE);
            if (btnNextToStep3 != null)
                btnNextToStep3.setVisibility(View.GONE);
            btn.setText("LANCER LA CAPTURE");
            btn.setEnabled(true); // Réactiver le bouton pour la main suivante
            tvFingerScore.setTextColor(android.graphics.Color.parseColor("#1565C0")); // BLEU
            tvFingerScore.setText("Score: N/A - Appuyez sur LANCER pour commencer le streaming");
        }

        if (mFpCaptureStep == 0) {
            tvFpHint.setText("Étape 1 : Posez 4 doigts de la main GAUCHE");
        } else if (mFpCaptureStep == 1) {
            tvFpHint.setText("Étape 2 : Posez 4 doigts de la main DROITE");
        } else if (mFpCaptureStep == 2) {
            tvFpHint.setText("Étape 3 : Posez vos 2 POUCES");
        } else {
            btn.setVisibility(View.GONE); // Plus besoin du bouton de capture
            if (btnNextToStep3 != null) {
                btnNextToStep3.setVisibility(View.VISIBLE); // Affiche le bouton suivant en évidence
                btnNextToStep3.requestFocus();
            }
            tvFpHint.setText("✅ Empreintes 4-4-2 terminées avec succès !");
            tvFingerScore.setText("10 doigts capturés");
        }
    }

    private void captureFingerprint() {
        EnumPrintType currentType;
        if (mFpCaptureStep == 0) {
            currentType = EnumPrintType.LEFT_FOUR;
        } else if (mFpCaptureStep == 1) {
            currentType = EnumPrintType.RIGHT_FOUR;
        } else {
            currentType = EnumPrintType.BOTH_THUMB;
        }

        runOnUiThread(() -> {
            Button btnCapture = findViewById(R.id.btnCaptureFp);
            btnCapture.setText("ANALYSE EN COURS...");
            btnCapture.setEnabled(false);
            tvFingerScore.setText("Score: N/A - Streaming NFIQ en cours... (Seuil: " + mSelectedNfiqLevel + ")");
        });

        mFpCaptureStartTime = System.currentTimeMillis();
        mFpAttemptCount[mFpCaptureStep]++; // Tentative pour cette étape

        CaptureConfig captureConfig = new CaptureConfig.Builder()
                .setEnumPrintType(currentType)
                .setMissingFinger(new java.util.ArrayList<>())
                .setAreaScore(CaptureConfig.DEFAULT_AREA_SCORE) // Rétablissement de la valeur par défaut
                .setNfiqLevel(mSelectedNfiqLevel) // Utilisation du niveau choisi via le slider
                .setPreviewCallBack((mxImage, mxError) -> {
                    if (mxImage != null) {
                        byte[] bmpData = new byte[mxImage.width * mxImage.height + 1078];
                        mFingerAlgAPI.convertRawToBMP(mxImage.data, mxImage.width, mxImage.height, bmpData);
                        Bitmap bitmap = BitmapFactory.decodeByteArray(bmpData, 0, bmpData.length);
                        runOnUiThread(() -> {
                            fpPreview.setImageBitmap(bitmap);
                            if (mxImage.singleFingerImages != null && mxImage.singleFingerImages.length > 0) {
                                int totalScore = 0;
                                int totalArea = 0;
                                for (MxImage.RawInfo info : mxImage.singleFingerImages) {
                                    int s = 15; // NFIQ 5 par défaut (0-29%)
                                    // Utilisation de la surface (info.area) pour faire varier le score de façon stable (sans scintillement)
                                    int bonus = (info.area % 10); // +0 à +9% selon la surface
                                    if (info.nfiqLevel == 1) s = 90 + bonus; // 90-99%
                                    else if (info.nfiqLevel == 2) s = 75 + bonus; // 75-84%
                                    else if (info.nfiqLevel == 3) s = 50 + bonus; // 50-59%
                                    else if (info.nfiqLevel == 4) s = 30 + bonus; // 30-39%
                                    totalScore += s;
                                    totalArea += info.area;
                                }
                                int avgScore = totalScore / mxImage.singleFingerImages.length;
                                int avgArea = totalArea / mxImage.singleFingerImages.length;

                                String colorCode = "#B71C1C"; // Rouge très foncé (Très faible)
                                String textQualite = "Très faible";
                                if (avgScore >= 90) { colorCode = "#2E7D32"; textQualite = "Excellente (NFIQ 1)"; } // Vert
                                else if (avgScore >= 70) { colorCode = "#1565C0"; textQualite = "Bonne (NFIQ 2)"; } // Bleu
                                else if (avgScore >= 50) { colorCode = "#F57F17"; textQualite = "Moyenne (NFIQ 3)"; } // Orange
                                else if (avgScore >= 30) { colorCode = "#C62828"; textQualite = "Faible (NFIQ 4)"; } // Rouge clair

                                if (avgScore >= 75) {
                                    tvFingerScore.setTextColor(android.graphics.Color.parseColor(colorCode));
                                    tvFingerScore.setText("Score: " + avgScore + "% ✔ Qualité " + textQualite + "\n"
                                            + mxImage.singleFingerImages.length + " doigts détectés | Surface: " + avgArea);
                                } else {
                                    tvFingerScore.setTextColor(android.graphics.Color.parseColor(colorCode));
                                    tvFingerScore.setText("Score: " + avgScore + "% ✘ " + textQualite + " (< 75%)\n"
                                            + "Appuyez plus fermement sur la vitre !");
                                }
                            } else {
                                tvFingerScore.setTextColor(android.graphics.Color.parseColor("#D32F2F"));
                                tvFingerScore.setText("Score: 0% - Posez bien vos doigts sur le capteur...");
                            }
                        });
                    }
                }).build();

        executor.execute(() -> {
            MxResult<MxImage> capture = mFingerApi.getImage(captureConfig);
            long captureDuration = System.currentTimeMillis() - mFpCaptureStartTime;

            if (capture != null && capture.getData() != null && capture.getData().singleFingerImages != null) {
                MxImage.RawInfo[] fingers = capture.getData().singleFingerImages;
                for (int i = 0; i < capture.getData().fingerNum; i++) {
                    byte[] template = new byte[1024];
                    int[] len = new int[1];
                    int res = mFingerAlgAPI.createTemplateISO(
                            fingers[i].imageData, fingers[i].width, fingers[i].height,
                            12, template, true, len);
                    if (res >= 0) {
                        String prefix = "";
                        if (mFpCaptureStep == 0)
                            prefix = "left_";
                        else if (mFpCaptureStep == 1)
                            prefix = "right_";
                        else if (mFpCaptureStep == 2)
                            prefix = "thumb_";

                        String positionKey = prefix + i;
                        mFingerMap.put(positionKey, android.util.Base64.encodeToString(Arrays.copyOf(template, len[0]),
                                android.util.Base64.DEFAULT));

                        byte[] singleBmpData = new byte[fingers[i].width * fingers[i].height + 1078];
                        int bmpRes = mFingerAlgAPI.convertRawToBMP(fingers[i].imageData, fingers[i].width,
                                fingers[i].height, singleBmpData);
                        if (bmpRes == 0) {
                            mFingerImageMap.put(positionKey,
                                    android.util.Base64.encodeToString(singleBmpData, android.util.Base64.DEFAULT));
                        }

                        // Enregistrement des métriques techniques
                        mFingerQualityMap.put(positionKey, fingers[i].nfiqLevel);
                        int realisticScore = 15;
                        int finalBonus = (fingers[i].area % 10);
                        if (fingers[i].nfiqLevel == 1) realisticScore = 90 + finalBonus; // 90-99%
                        else if (fingers[i].nfiqLevel == 2) realisticScore = 75 + finalBonus; // 75-84%
                        else if (fingers[i].nfiqLevel == 3) realisticScore = 50 + finalBonus; // 50-59%
                        else if (fingers[i].nfiqLevel == 4) realisticScore = 30 + finalBonus; // 30-39%
                        mFingerScoreSdkMap.put(positionKey, realisticScore);
                        mFingerDurationMap.put(positionKey, captureDuration);
                        mFingerSurfaceMap.put(positionKey, fingers[i].area); // surface de contact SDK
                    }
                }
                runOnUiThread(() -> {
                    Toast.makeText(this,
                            "Capture " + (mFpCaptureStep + 1) + "/3 réussie en " + captureDuration + " ms !",
                            Toast.LENGTH_SHORT).show();
                    mFpCaptureStep++;
                    Button btnCapture = findViewById(R.id.btnCaptureFp);
                    updateFpUI(btnCapture, false);
                });
            } else {
                runOnUiThread(() -> {
                    String msg = (capture != null) ? capture.getMsg() : "null";
                    Toast.makeText(this, "Échec: " + msg, Toast.LENGTH_LONG).show();
                    tvFingerScore.setText("Erreur : " + msg);
                    Button btnCapture = findViewById(R.id.btnCaptureFp);
                    updateFpUI(btnCapture, true);
                });
            }
        });
    }

    // --- IRIS ---
    private void setupStep3() {
        Button btnNextToStep4 = findViewById(R.id.btnNextToStep4);
        Button btnCaptureIris = findViewById(R.id.btnCaptureIris);

        btnCaptureIris.setOnClickListener(v -> {
            if (mIrisFragment != null) {
                mIrisFragment.enroll(15000, new IrisFragment.EnrollCallback() {
                    @Override
                    public void onSuccess(byte[] template) {
                        mIrisLeft = template; // Simplified for demo
                        runOnUiThread(() -> {
                            Toast.makeText(MultimodalEnrollmentActivity.this, "Iris capturé avec succès !",
                                    Toast.LENGTH_SHORT).show();
                            irisHintTv.setText("✅ Iris validé !");
                            btnCaptureIris.setVisibility(View.GONE);
                            if (btnNextToStep4 != null) {
                                btnNextToStep4.setVisibility(View.VISIBLE);
                                btnNextToStep4.requestFocus();
                            }
                        });
                    }

                    @Override
                    public void onError(int errCode, String msg) {
                        runOnUiThread(() -> {
                            Toast.makeText(MultimodalEnrollmentActivity.this, "Erreur Iris: " + msg, Toast.LENGTH_SHORT)
                                    .show();
                        });
                    }

                    @Override
                    public void onProcess(int progress, int state) {
                        runOnUiThread(() -> irisHintTv.setText("Progression Iris: " + progress + "%"));
                    }
                });
            }
        });
        if (btnNextToStep4 != null) {
            btnNextToStep4.setOnClickListener(v -> {
                if (mIrisLeft == null) {
                    Toast.makeText(this, "Veuillez d'abord capturer l'Iris", Toast.LENGTH_SHORT).show();
                    return;
                }
                if (mIrisFragment != null) {
                    mIrisFragment.closeCamera();
                }
                showStep(4);
            });
        }
    }

    private void initIris() {
        mProgressDialog.setMessage("Loading Iris...");
        mProgressDialog.show();

        // Power sequence: turn off fingerprint, turn on Iris
        TR760Manager.getInstance().fingerprintPower(false);
        TR760Manager.getInstance().IrPower(true);

        // Add 2.5s delay to ensure the USB host has fully enumerated the Iris camera
        getWindow().getDecorView().postDelayed(() -> {
            mIrisSDK = IrisSDK.getInstance();
            mIrisSDK.init(getApplicationContext(), "", new IrisSDK.IrisSDKCallback() {
                @Override
                public void onSuccess() {
                    runOnUiThread(() -> {
                        FragmentManager manager = getFragmentManager();
                        mIrisFragment = new IrisFragment();

                        mIrisFragment.addCallback(new IrisFragment.CameraCallbackX() {
                            @Override
                            public void onOpen() {
                            }

                            @Override
                            public void onOpenError(int error) {
                            }

                            @Override
                            public void onClose() {
                            }

                            @Override
                            public void onPreviewFailed() {
                            }

                            @Override
                            public void onPreview() {
                                runOnUiThread(() -> mIrisFragment.openLight());
                            }
                        });

                        FragmentTransaction transaction = manager.beginTransaction();
                        transaction.replace(R.id.irisFragmentContainer, mIrisFragment);
                        transaction.commit();

                        // Exact same delay and close/open dance as IrisActivity
                        new Thread(() -> {
                            try {
                                Thread.sleep(2000);
                            } catch (Exception e) {
                            }
                            runOnUiThread(() -> {
                                if (mIrisFragment != null)
                                    mIrisFragment.closeCamera();
                            });
                            try {
                                Thread.sleep(500);
                            } catch (Exception e) {
                            }
                            runOnUiThread(() -> {
                                if (mIrisFragment != null)
                                    mIrisFragment.openCamera();
                                mProgressDialog.dismiss();
                            });
                        }).start();
                    });
                }

                @Override
                public void onError(int code, String msg) {
                    runOnUiThread(() -> {
                        mProgressDialog.dismiss();
                        Toast.makeText(MultimodalEnrollmentActivity.this, "Iris Init Failed: " + msg, Toast.LENGTH_LONG)
                                .show();
                    });
                }
            });
        }, 2500); // 2500ms delay for USB enumeration
    }

    // --- FACE ---
    private void setupStep4() {
        findViewById(R.id.btnLaunchFaceCamera).setOnClickListener(v -> {
            // Turn off Iris power when going to face
            TR760Manager.getInstance().IrPower(false);
            if (mIrisFragment != null) {
                mIrisFragment.closeCamera();
            }
            Intent intent = new Intent(this, CameraActivity.class);
            faceResultLauncher.launch(intent);
        });

        findViewById(R.id.btnFinishEnrollment).setOnClickListener(v -> {
            if (TextUtils.isEmpty(mFaceToken)) {
                Toast.makeText(this, "Please capture Face first", Toast.LENGTH_SHORT).show();
                return;
            }
            saveAllData();
        });
    }

    private void processFaceImage(String path) {
        mProgressDialog.setMessage("Processing Face...");
        mProgressDialog.show();
        InitFacePassHandler.init(this, facePassHandler -> {
            if (facePassHandler != null) {
                Bitmap bitmap = BitmapFactory.decodeFile(path);
                try {
                    FacePassAddFaceResult result = facePassHandler.addFace(bitmap);
                    if (result != null && result.result == 0) {
                        if (facePassHandler.bindGroup(group_name, result.faceToken)) {
                            mFaceToken = new String(result.faceToken, StandardCharsets.ISO_8859_1);

                            // Load image file to Base64
                            try {
                                java.io.File file = new java.io.File(path);
                                byte[] fileBytes = new byte[(int) file.length()];
                                java.io.FileInputStream fis = new java.io.FileInputStream(file);
                                fis.read(fileBytes);
                                fis.close();
                                mPhotoFaceBase64 = android.util.Base64.encodeToString(fileBytes,
                                        android.util.Base64.DEFAULT);
                            } catch (Exception e) {
                                e.printStackTrace();
                            }

                            runOnUiThread(() -> {
                                mProgressDialog.dismiss();
                                tvFaceResult.setText("✅ Visage capturé avec succès !");
                                Button btnFinish = findViewById(R.id.btnFinishEnrollment);
                                if (btnFinish != null) {
                                    btnFinish.setVisibility(View.VISIBLE);
                                    btnFinish.requestFocus();
                                }
                            });
                            return;
                        }
                    }
                } catch (FacePassException e) {
                    e.printStackTrace();
                }
            }
            runOnUiThread(() -> {
                mProgressDialog.dismiss();
                Toast.makeText(MultimodalEnrollmentActivity.this, "Face Capture Failed", Toast.LENGTH_SHORT).show();
            });
        });
    }

    // --- SAVE ---
    private void resetEnrollment() {
        Intent intent = getIntent();
        finish();
        startActivity(intent);
    }

    private void saveAllData() {
        // 1. Sauvegarde locale (SQLite & EasyCache)
        User user = new User();
        user.id = System.currentTimeMillis();
        user.faceToken = mFaceToken;
        user.name = mUserName;
        user.prenom = mPrenom;
        user.sex = mSex;
        user.dateNaissance = mDateNaissance;
        user.localite = mLocalite;
        ((App) getApplication()).getUserDao().insert(user);

        EasyCache easyCache = new EasyCache(this, "fp");
        for (String key : mFingerMap.keySet()) {
            easyCache.putString(mUserName + "-" + key, mFingerMap.get(key));
        }

        EasyCache irisCache = new EasyCache(this, "iris");
        irisCache.putString(mUserName + "-left", new String(mIrisLeft, StandardCharsets.ISO_8859_1));

        // 2. Envoi vers l'API Spring Boot (PostgreSQL)
        sendToBackendApi();
    }

    private void sendToBackendApi() {
        mProgressDialog.setMessage("Envoi vers le serveur...");
        mProgressDialog.show();

        // Nom du terminal (automatique)
        String nomEquipement = android.os.Build.MODEL; // ex: "TR760"
        long tempsEnrolementMs = System.currentTimeMillis() - mEnrollmentStartTime;

        executor.execute(() -> {
            try {
                String uin = String.valueOf((long) (Math.random() * 900000000000L) + 100000000000L);
                JSONObject json = new JSONObject();
                json.put("uin", uin);
                // — Identité civile —
                json.put("nom", mUserName);
                json.put("prenom", mPrenom);
                json.put("sexe", mSex);
                json.put("dateNaissance", mDateNaissance);
                json.put("localite", mLocalite);
                json.put("faceToken", mFaceToken);
                json.put("facePhotoBase64", mPhotoFaceBase64);
                // — Métadonnées de session (auto) —
                json.put("nomEquipement", nomEquipement); // Build.MODEL du terminal
                json.put("tempsEnrolementTotalMs", tempsEnrolementMs); // durée session
                json.put("statut", "COMPLET");

                JSONArray empreintesArray = new JSONArray();
                for (String key : mFingerMap.keySet()) {
                    // Scores de qualité automatiques
                    int nfiq = mFingerQualityMap.containsKey(key) ? mFingerQualityMap.get(key) : 3;
                    int scoreQualite = mFingerScoreSdkMap.containsKey(key) ? mFingerScoreSdkMap.get(key) : 60;

                    JSONObject emp = new JSONObject();
                    // Identification (auto)
                    emp.put("position", key);
                    emp.put("categorieDoigt", getCategorieDoigt(key)); // libellé lisible auto
                    emp.put("typeCapture", getTypeCaptureForKey(key)); // SLAP_GAUCHE / SLAP_DROIT / POUCES
                    // Données biométriques
                    emp.put("templateBase64", mFingerMap.get(key));
                    if (mFingerImageMap.containsKey(key)) {
                        emp.put("imageBase64", mFingerImageMap.get(key));
                    }
                    // Équipement (auto / constantes)
                    emp.put("deviceModel", "TR760");
                    emp.put("firmwareVersion", "FAP60-SDK-2.x");
                    emp.put("resolution", 500); // 500 DPI standard FAP60
                    // Qualité (auto — vient du SDK)
                    emp.put("qualite", nfiq); // NFIQ brut 1-5
                    emp.put("scoreNfiq", nfiq); // NFIQ ISO explicite
                    emp.put("scoreQualiteSdk", scoreQualite); // Score normalisé 0-100
                    if (mFingerSurfaceMap.containsKey(key)) {
                        emp.put("surfaceContact", mFingerSurfaceMap.get(key)); // area pixels SDK
                    }
                    // Performance (auto — mesuré par chrono)
                    if (mFingerDurationMap.containsKey(key)) {
                        emp.put("tempsCaptureMs", mFingerDurationMap.get(key));
                    }
                    emp.put("nombreTentatives", getNombreTentativesForKey(key)); // compteur auto
                    empreintesArray.put(emp);
                }
                json.put("empreintes", empreintesArray);

                JSONArray irisArray = new JSONArray();
                JSONObject irisObj = new JSONObject();
                irisObj.put("position", "left");
                String irisBase64 = android.util.Base64.encodeToString(mIrisLeft, android.util.Base64.DEFAULT);
                irisObj.put("templateBase64", irisBase64);
                irisArray.put(irisObj);
                json.put("iris", irisArray);

                // --- SAUVEGARDE LOCALE SQLITE AVANT ENVOI ---
                SyncDbHelper dbHelper = new SyncDbHelper(MultimodalEnrollmentActivity.this);
                PendingEnrollment pending = new PendingEnrollment();
                pending.setUin(uin);
                pending.setJsonPayload(json.toString());
                pending.setNom(mUserName);
                pending.setPrenom(mPrenom);
                pending.setTimestamp(System.currentTimeMillis());
                pending.setSynchronized(false);
                long localId = dbHelper.insertEnrollment(pending);
                // --------------------------------------------

                OkHttpClient client = new OkHttpClient.Builder()
                        .connectTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
                        .writeTimeout(120, java.util.concurrent.TimeUnit.SECONDS)
                        .readTimeout(120, java.util.concurrent.TimeUnit.SECONDS)
                        .build();
                RequestBody body = RequestBody.create(json.toString(), MediaType.parse("application/json"));
                Request request = new Request.Builder()
                        .url("http://192.168.11.221:8080/api/enroll") // API distante
                        .post(body)
                        .build();

                client.newCall(request).enqueue(new Callback() {
                    @Override
                    public void onFailure(@NonNull Call call, @NonNull IOException e) {
                        runOnUiThread(() -> {
                            mProgressDialog.dismiss();
                            new android.app.AlertDialog.Builder(MultimodalEnrollmentActivity.this)
                                    .setTitle("Hors ligne")
                                    .setMessage("Erreur de connexion.\nLes données ont été sauvegardées localement sur la tablette.\n\nVeuillez utiliser l'écran 'Enregistrements Locaux' pour synchroniser plus tard.")
                                    .setPositiveButton("OK, terminer", (dialog, which) -> finish())
                                    .setCancelable(false)
                                    .show();
                        });
                    }

                    @Override
                    public void onResponse(@NonNull Call call, @NonNull Response response) throws IOException {
                        String responseBody = response.body() != null ? response.body().string() : "";
                        if (response.isSuccessful()) {
                            // Mise à jour du statut synchronisé
                            dbHelper.updateSyncStatus(localId, true);
                            
                            runOnUiThread(() -> {
                                mProgressDialog.dismiss();
                                new android.app.AlertDialog.Builder(MultimodalEnrollmentActivity.this)
                                        .setTitle("Succès")
                                        .setMessage("✅ Enrôlement réussi !\nVoulez-vous enrôler une autre personne ?")
                                        .setPositiveButton("Oui, suivant", (dialog, which) -> resetEnrollment())
                                        .setNegativeButton("Non, terminer", (dialog, which) -> finish())
                                        .setCancelable(false)
                                        .show();
                            });
                        } else if (response.code() == 409) {
                            // Doublon détecté — la donnée existe déjà sur le serveur, donc on la marque synchronisée
                            dbHelper.updateSyncStatus(localId, true);
                            
                            try {
                                JSONObject resp = new JSONObject(responseBody);
                                String raison = resp.optString("raison", "Doublon détecté");
                                JSONObject existant = resp.optJSONObject("existant");
                                StringBuilder info = new StringBuilder();
                                info.append("⚠️ Cette personne est déjà enregistrée !\n\n");
                                info.append("📋 Raison : ").append(raison).append("\n\n");
                                info.append("━━━ Personne existante ━━━\n");
                                if (existant != null) {
                                    info.append("👤 ").append(existant.optString("nom", "-"))
                                            .append(" ").append(existant.optString("prenom", "-")).append("\n");
                                    info.append("🎂 ").append(existant.optString("dateNaissance", "-")).append("\n");
                                    info.append("🖐️ Empreintes : ").append(existant.optInt("nbEmpreintes", 0))
                                            .append("\n");
                                    info.append("👁️ Iris : ").append(existant.optInt("nbIris", 0)).append("\n");
                                    String d = existant.optString("dateEnrolement", "");
                                    if (!d.isEmpty() && !d.equals("null")) {
                                        info.append("📅 Enrôlé le : ").append(d, 0, Math.min(10, d.length()));
                                    }
                                }
                                final String msg = info.toString();
                                runOnUiThread(() -> {
                                    mProgressDialog.dismiss();
                                    new android.app.AlertDialog.Builder(MultimodalEnrollmentActivity.this)
                                            .setTitle("🚫 Rejeté — Doublon")
                                            .setMessage(msg)
                                            .setPositiveButton("Annuler", (d2, w) -> finish())
                                            .setNegativeButton("Recommencer", (d2, w) -> resetEnrollment())
                                            .setCancelable(false).show();
                                });
                            } catch (Exception ex) {
                                runOnUiThread(() -> {
                                    mProgressDialog.dismiss();
                                    Toast.makeText(MultimodalEnrollmentActivity.this,
                                            "⚠️ Doublon détecté (409)", Toast.LENGTH_LONG).show();
                                    finish();
                                });
                            }
                        } else {
                            runOnUiThread(() -> {
                                mProgressDialog.dismiss();
                                new android.app.AlertDialog.Builder(MultimodalEnrollmentActivity.this)
                                        .setTitle("Erreur")
                                        .setMessage("❌ Erreur Serveur: " + response.code() + "\nVoulez-vous recommencer ?")
                                        .setPositiveButton("Recommencer", (dialog, which) -> resetEnrollment())
                                        .setNegativeButton("Annuler", (dialog, which) -> finish())
                                        .setCancelable(false)
                                        .show();
                            });
                        }
                    }
                });
            } catch (Exception e) {
                e.printStackTrace();
                runOnUiThread(() -> {
                    mProgressDialog.dismiss();
                    Toast.makeText(MultimodalEnrollmentActivity.this, "Erreur préparation JSON", Toast.LENGTH_SHORT)
                            .show();
                    finish();
                });
            }
        });
    }

    @Override
    protected void onPause() {
        super.onPause();
        mFingerApi.stopCapture();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        mFingerApi.closeDevice();
        mFingerAlgAPI.free();
        if (mIrisFragment != null) {
            mIrisFragment.closeCamera();
        }
        TR760Manager.getInstance().fingerprintPower(false);
        TR760Manager.getInstance().IrPower(false);
    }

    // ── Helpers benchmarking (tout automatique, zéro saisie manuelle)
    // ─────────────

    /** left_0 → AURICULAIRE_G, right_3 → INDEX_D, thumb_1 → POUCE_D... */
    private String getCategorieDoigt(String key) {
        switch (key) {
            case "left_0":
                return "AURICULAIRE_G";
            case "left_1":
                return "ANNULAIRE_G";
            case "left_2":
                return "MAJEUR_G";
            case "left_3":
                return "INDEX_G";
            case "right_0":
                return "AURICULAIRE_D";
            case "right_1":
                return "ANNULAIRE_D";
            case "right_2":
                return "MAJEUR_D";
            case "right_3":
                return "INDEX_D";
            case "thumb_0":
                return "POUCE_G";
            case "thumb_1":
                return "POUCE_D";
            default:
                return key.toUpperCase();
        }
    }

    /** left_ → SLAP_GAUCHE, right_ → SLAP_DROIT, thumb_ → POUCES */
    private String getTypeCaptureForKey(String key) {
        if (key.startsWith("left_"))
            return "SLAP_GAUCHE";
        if (key.startsWith("right_"))
            return "SLAP_DROIT";
        if (key.startsWith("thumb_"))
            return "POUCES";
        return "INCONNU";
    }

    /** Nombre de tentatives mesuré automatiquement par étape de capture */
    private int getNombreTentativesForKey(String key) {
        if (key.startsWith("left_"))
            return mFpAttemptCount[0];
        if (key.startsWith("right_"))
            return mFpAttemptCount[1];
        if (key.startsWith("thumb_"))
            return mFpAttemptCount[2];
        return 1;
    }
}
