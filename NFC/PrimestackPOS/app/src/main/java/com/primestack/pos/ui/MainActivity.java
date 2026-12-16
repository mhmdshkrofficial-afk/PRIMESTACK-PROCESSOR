package com.primestack.pos.ui;

import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.method.ScrollingMovementMethod;
import android.util.Log;
import android.view.View;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.primestack.pos.BuildConfig;
import com.primestack.pos.R;
import com.primestack.pos.nfc.AcsReaderManager;
import com.primestack.pos.nfc.EmvCardReader;
import com.primestack.pos.network.PrimestackApi;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * MainActivity — PRIMESTACK POS Terminal (Production)
 */
public class MainActivity extends AppCompatActivity implements AcsReaderManager.ReaderListener {

    private static final String TAG            = "POS";
    private static final int    RESET_DELAY_MS = 5000;

    // Views
    private TextView tvReaderStatus, tvReaderName, tvTapStatus, tvCardInfo,
                     tvResult, tvTxnId, tvLog;
    private View     readerStatusDot, resultCard;
    private com.google.android.material.textfield.TextInputEditText etAmount;
    private Spinner  spinnerCurrency, spinnerMcc;
    private com.google.android.material.button.MaterialButton btnCharge;

    // State
    private AcsReaderManager      mReaderManager;
    private SharedPreferences     mPrefs;
    private final Handler         mMainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService mExecutor    = Executors.newSingleThreadExecutor();
    private volatile EmvCardReader.CardData mCardData          = null;
    private volatile boolean                mPaymentInProgress = false;

    // ── Lifecycle ─────────────────────────────────────────────────────────

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(R.layout.activity_main);

        mPrefs = getSharedPreferences("pos_prefs", MODE_PRIVATE);
        bindViews();
        setupCurrencySpinner();
        setupMccSpinner();
        setupClickListeners();
        setupBackPress();

        mReaderManager = AcsReaderManager.getInstance(this);
        mReaderManager.setListener(this);
    }

    @Override protected void onResume()  { super.onResume();  mReaderManager.registerReceiver(); }
    @Override protected void onDestroy() { super.onDestroy(); mReaderManager.unregisterReceiver(); mExecutor.shutdown(); }

    // ── View binding ──────────────────────────────────────────────────────

    private void bindViews() {
        tvReaderStatus  = findViewById(R.id.tvReaderStatus);
        tvReaderName    = findViewById(R.id.tvReaderName);
        readerStatusDot = findViewById(R.id.readerStatusDot);
        etAmount        = findViewById(R.id.etAmount);
        spinnerCurrency = findViewById(R.id.spinnerCurrency);
        spinnerMcc      = findViewById(R.id.spinnerMcc);
        tvTapStatus     = findViewById(R.id.tvTapStatus);
        tvCardInfo      = findViewById(R.id.tvCardInfo);
        tvResult        = findViewById(R.id.tvResult);
        tvTxnId         = findViewById(R.id.tvTxnId);
        resultCard      = findViewById(R.id.resultCard);
        btnCharge       = findViewById(R.id.btnCharge);
        tvLog           = findViewById(R.id.tvLog);
        tvLog.setMovementMethod(new ScrollingMovementMethod());
    }

    // ── Spinners ──────────────────────────────────────────────────────────

    private void setupCurrencySpinner() {
        String[] currencies = {"AED", "USD", "EUR", "GBP", "SAR", "INR"};
        ArrayAdapter<String> a = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_item, currencies);
        a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinnerCurrency.setAdapter(a);
        String saved = mPrefs.getString(getString(R.string.pref_currency), "AED");
        for (int i = 0; i < currencies.length; i++)
            if (currencies[i].equals(saved)) { spinnerCurrency.setSelection(i); break; }
    }

    private void setupMccSpinner() {
        String[] mccLabels = getResources().getStringArray(R.array.mcc_labels);
        ArrayAdapter<String> a = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_item, mccLabels);
        a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinnerMcc.setAdapter(a);
        String   saved    = mPrefs.getString(getString(R.string.pref_mcc), PrimestackApi.DEFAULT_MCC);
        String[] mccCodes = getResources().getStringArray(R.array.mcc_codes);
        for (int i = 0; i < mccCodes.length; i++)
            if (mccCodes[i].equals(saved)) { spinnerMcc.setSelection(i); break; }
    }

    private String selectedMcc() {
        int      pos   = spinnerMcc.getSelectedItemPosition();
        String[] codes = getResources().getStringArray(R.array.mcc_codes);
        return (pos >= 0 && pos < codes.length) ? codes[pos] : PrimestackApi.DEFAULT_MCC;
    }

    // ── Click listeners ───────────────────────────────────────────────────

    private void setupClickListeners() {
        findViewById(R.id.btnSettings).setOnClickListener(v ->
                startActivity(new Intent(this, SettingsActivity.class)));

        btnCharge.setOnClickListener(v -> {
            if (mCardData != null && !mPaymentInProgress) processPayment();
        });

        findViewById(R.id.tapArea).setOnClickListener(v -> {
            if (!mReaderManager.isConnected()) {
                Toast.makeText(this, "Connect the ACS reader first", Toast.LENGTH_SHORT).show();
                return;
            }
            resetForNextTap();
        });
    }

    private void setupBackPress() {
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() {
                if (mPaymentInProgress) {
                    Toast.makeText(MainActivity.this,
                            "Payment in progress — please wait", Toast.LENGTH_SHORT).show();
                } else {
                    new AlertDialog.Builder(MainActivity.this)
                            .setTitle("Exit POS")
                            .setMessage("Close the PRIMESTACK POS terminal?")
                            .setPositiveButton("Exit", (d, w) -> finish())
                            .setNegativeButton("Cancel", null)
                            .show();
                }
            }
        });
    }

    // ── AcsReaderManager.ReaderListener ──────────────────────────────────

    @Override
    public void onReaderConnected(String readerName) {
        mMainHandler.post(() -> {
            tvReaderStatus.setText(getString(R.string.label_reader_connected));
            tvReaderName.setText(readerName);
            readerStatusDot.setBackgroundResource(R.drawable.dot_green);
            tvReaderStatus.setTextColor(Color.parseColor("#16A34A"));
            setTapStatus("Reader ready — tap card to pay", "#94A3B8");
            log("Reader: " + readerName);
        });
    }

    @Override
    public void onReaderDisconnected() {
        mMainHandler.post(() -> {
            tvReaderStatus.setText(getString(R.string.label_reader_disconnected));
            tvReaderName.setText("");
            readerStatusDot.setBackgroundResource(R.drawable.dot_grey);
            tvReaderStatus.setTextColor(Color.parseColor("#94A3B8"));
            setTapStatus("No reader — plug in ACS reader", "#EF4444");
            mCardData = null;
            btnCharge.setEnabled(false);
            log("Reader disconnected");
        });
    }

    @Override
    public void onCardPresented(int slotNum) {
        mMainHandler.post(() -> {
            setTapStatus("Reading card…", "#F59E0B");
            tvCardInfo.setVisibility(View.GONE);
            resultCard.setVisibility(View.GONE);
            log("Card detected on slot " + slotNum);
        });
        mExecutor.execute(() -> readEmvCard(slotNum));
    }

    @Override
    public void onCardRemoved(int slotNum) {
        mMainHandler.post(() -> {
            if (!mPaymentInProgress)
                setTapStatus("Card removed — tap again to pay", "#94A3B8");
        });
    }

    @Override
    public void onError(String message) {
        mMainHandler.post(() -> {
            setTapStatus("Error: " + message, "#EF4444");
            log("ERROR: " + message);
        });
    }

    // ── EMV card reading ──────────────────────────────────────────────────

    private void readEmvCard(int slotNum) {
        byte[] response = new byte[258];
        int len;
        try {
            byte[] atr = mReaderManager.powerOn(slotNum);
            if (atr == null) { postError("Failed to power on card"); return; }

            len = mReaderManager.transmit(slotNum, EmvCardReader.SELECT_PPSE, response);
            if (len < 0 || !EmvCardReader.isSuccess(response, len)) {
                postError("PPSE select failed — tap again"); return;
            }

            byte[]   aid   = extractFirstAid(response, len);
            String   brand = (aid != null) ? EmvCardReader.brandFromAid(aid) : null;

            if (aid == null) {
                String[][] fallbacks = {
                    {EmvCardReader.AID_VISA,        "Visa"},
                    {EmvCardReader.AID_MASTERCARD,  "Mastercard"},
                    {EmvCardReader.AID_AMEX,        "Amex"},
                    {EmvCardReader.AID_DISCOVER,    "Discover"}
                };
                for (String[] fb : fallbacks) {
                    byte[] fbAid = EmvCardReader.hexToBytes(fb[0]);
                    int    r     = mReaderManager.transmit(slotNum,
                                       EmvCardReader.buildSelectAid(fbAid), response);
                    if (r > 0 && EmvCardReader.isSuccess(response, r)) {
                        aid = fbAid; brand = fb[1]; break;
                    }
                }
            }
            if (aid == null) { postError("No payment application on card"); return; }

            len = mReaderManager.transmit(slotNum, EmvCardReader.buildSelectAid(aid), response);
            if (len < 0 || !EmvCardReader.isSuccess(response, len)) {
                postError("AID select failed"); return;
            }

            len = mReaderManager.transmit(slotNum, EmvCardReader.GET_PROCESSING_OPTIONS, response);
            if (len < 0 || !EmvCardReader.isSuccess(response, len)) {
                postError("GPO failed"); return;
            }

            byte[] allTlv = new byte[8192];
            int    total  = 0;
            if (len > 0) { System.arraycopy(response, 0, allTlv, 0, len); total = len; }

            for (int sfi = 1; sfi <= 10; sfi++) {
                for (int rec = 1; rec <= 8; rec++) {
                    int rl = mReaderManager.transmit(slotNum,
                                 EmvCardReader.buildReadRecord(sfi, rec), response);
                    if (rl < 2 || !EmvCardReader.isSuccess(response, rl)) break;
                    if (total + rl <= allTlv.length) {
                        System.arraycopy(response, 0, allTlv, total, rl); total += rl;
                    }
                }
            }

            EmvCardReader.CardData card = EmvCardReader.parseCardData(allTlv, total, brand);
            if (card.pan == null) { postError("Could not read card — tap again"); return; }

            mCardData = card;
            final String bf = (brand != null) ? brand : "Card";
            final String lf = card.lastFour;
            log("Card: " + bf + " ****" + lf);
            mMainHandler.post(() -> {
                setTapStatus("Card ready — press Charge", "#16A34A");
                tvCardInfo.setText(bf + " ending in " + lf);
                tvCardInfo.setVisibility(View.VISIBLE);
                btnCharge.setEnabled(true);
                btnCharge.setText("Charge " + bf + " ****" + lf);
            });
        } catch (Exception e) {
            Log.e(TAG, "EMV read error", e);
            postError("Card read error — tap again");
        }
    }

    private byte[] extractFirstAid(byte[] data, int len) {
        for (int i = 0; i < len - 2; i++) {
            if ((data[i] & 0xFF) == EmvCardReader.TAG_DIRECTORY_ENTRY) {
                int dirLen = data[i + 1] & 0xFF;
                int j = i + 2, end = j + dirLen;
                while (j < end - 1 && j < len - 1) {
                    if ((data[j] & 0xFF) == EmvCardReader.TAG_AID) {
                        int aidLen = data[j + 1] & 0xFF;
                        if (j + 2 + aidLen <= len) {
                            byte[] aid = new byte[aidLen];
                            System.arraycopy(data, j + 2, aid, 0, aidLen);
                            return aid;
                        }
                    }
                    if (j + 1 >= len) break;
                    j += 2 + (data[j + 1] & 0xFF);
                }
            }
        }
        return null;
    }

    // ── Payment submission ────────────────────────────────────────────────

    private void processPayment() {
        String amountStr = etAmount.getText() != null ? etAmount.getText().toString().trim() : "";
        double amount;
        try {
            amount = Double.parseDouble(amountStr);
            if (amount < 0.50) throw new NumberFormatException();
        } catch (NumberFormatException e) {
            Toast.makeText(this, "Enter a valid amount (minimum 0.50)", Toast.LENGTH_SHORT).show();
            return;
        }

        String serverUrl = mPrefs.getString(getString(R.string.pref_server_url),
                BuildConfig.SERVER_BASE_URL);
        if (serverUrl == null || serverUrl.trim().isEmpty()) {
            new AlertDialog.Builder(this)
                    .setTitle("Server not configured")
                    .setMessage("Go to Settings and enter the server URL.")
                    .setPositiveButton("Settings", (d, w) ->
                            startActivity(new Intent(this, SettingsActivity.class)))
                    .setNegativeButton("Cancel", null).show();
            return;
        }

        final String currency    = (String) spinnerCurrency.getSelectedItem();
        final String mcc         = selectedMcc();
        final String merchantKey = mPrefs.getString(getString(R.string.pref_merchant_key), "");
        final String terminalId  = mPrefs.getString(getString(R.string.pref_terminal_id), "TERM_POS_001");
        final EmvCardReader.CardData card = mCardData;
        final double finalAmount  = amount;
        final String finalUrl     = serverUrl;

        mPaymentInProgress = true;
        btnCharge.setEnabled(false);
        setTapStatus("Processing…", "#F59E0B");
        resultCard.setVisibility(View.GONE);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        mPrefs.edit()
                .putString(getString(R.string.pref_currency), currency)
                .putString(getString(R.string.pref_mcc), mcc)
                .apply();

        mExecutor.execute(() -> {
            PrimestackApi        api    = new PrimestackApi(finalUrl, merchantKey);
            PrimestackApi.ApiResult res = api.processNfcPayment(
                    card.pan, card.lastFour, card.cardBrand, card.expiry,
                    finalAmount, currency, card.entryMethod,
                    terminalId, card.cryptogram, mcc);
            mMainHandler.post(() -> showResult(res, finalAmount, currency));
        });
    }

    // ── Result display ────────────────────────────────────────────────────

    private void showResult(PrimestackApi.ApiResult result, double amount, String currency) {
        mPaymentInProgress = false;
        resultCard.setVisibility(View.VISIBLE);

        if (result.success) {
            tvResult.setText("✓  " + currency + " "
                    + String.format(Locale.US, "%.2f", amount) + "  APPROVED");
            tvResult.setTextColor(Color.parseColor("#16A34A"));
            tvTxnId.setText("TXN: " + (result.transactionId != null
                    ? result.transactionId : result.tapSessionId));
            setTapStatus("Approved ✓", "#16A34A");
            log("APPROVED TXN=" + result.transactionId + " " + result.processingTimeMs + "ms");
            mMainHandler.postDelayed(this::resetForNextTap, RESET_DELAY_MS);

        } else if (result.clientSecret != null) {
            tvResult.setText("⏳  AWAITING WALLET CONFIRMATION");
            tvResult.setTextColor(Color.parseColor("#F59E0B"));
            tvTxnId.setText("PI: " + result.paymentIntentId);
            setTapStatus("Use Google Pay / Apple Pay to confirm", "#F59E0B");
            log("CAPTURED PI=" + result.paymentIntentId);
            mMainHandler.postDelayed(() -> btnCharge.setEnabled(mCardData != null), 2000);

        } else {
            String msg = result.message != null ? result.message : "Payment not processed";
            tvResult.setText("✗  DECLINED");
            tvResult.setTextColor(Color.parseColor("#DC2626"));
            tvTxnId.setText(msg);
            setTapStatus("Declined — try again", "#EF4444");
            log("DECLINED: " + msg);
            mMainHandler.postDelayed(() -> btnCharge.setEnabled(mCardData != null), 2000);
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private void resetForNextTap() {
        mCardData = null;
        mPaymentInProgress = false;
        btnCharge.setEnabled(false);
        btnCharge.setText("Tap Card to Charge");
        tvCardInfo.setVisibility(View.GONE);
        etAmount.setText("");
        resultCard.setVisibility(View.GONE);
        setTapStatus(mReaderManager.isConnected()
                ? "Ready — tap card to pay" : "No reader — plug in ACS reader",
                mReaderManager.isConnected() ? "#94A3B8" : "#EF4444");
    }

    private void setTapStatus(String text, String colorHex) {
        tvTapStatus.setText(text);
        try { tvTapStatus.setTextColor(Color.parseColor(colorHex)); } catch (Exception ignored) {}
    }

    private void postError(String message) {
        mMainHandler.post(() -> {
            setTapStatus(message, "#EF4444");
            log("ERROR: " + message);
            mCardData = null;
            btnCharge.setEnabled(false);
        });
    }

    private void log(String msg) {
        String ts = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
        mMainHandler.post(() -> {
            String[] lines = (ts + " " + msg + "\n" + tvLog.getText()).split("\n");
            StringBuilder sb = new StringBuilder();
            int start = Math.max(0, lines.length - 20);
            for (int i = start; i < lines.length; i++) sb.append(lines[i]).append("\n");
            tvLog.setText(sb.toString());
        });
    }
}
