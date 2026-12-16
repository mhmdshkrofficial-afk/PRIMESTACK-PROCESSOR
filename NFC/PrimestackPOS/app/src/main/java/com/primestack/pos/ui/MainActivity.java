package com.primestack.pos.ui;

import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.method.ScrollingMovementMethod;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.FrameLayout;
import android.widget.GridLayout;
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

public class MainActivity extends AppCompatActivity implements AcsReaderManager.ReaderListener {

    private static final String TAG            = "POS";
    private static final int    RESET_DELAY_MS = 5000;

    // Views
    private TextView tvReaderStatus, tvReaderName, tvTapStatus, tvCardInfo,
                     tvResult, tvTxnId, tvLog;
    private View     readerStatusDot, resultCard;
    private com.google.android.material.textfield.TextInputEditText etAmount;
    private Spinner  spinnerCurrency, spinnerMcc;
    private GridLayout mccGrid;
    private com.google.android.material.button.MaterialButton btnCharge;
    private com.google.android.material.button.MaterialButton btnScanReader;

    // State
    private AcsReaderManager      mReaderManager;
    private SharedPreferences     mPrefs;
    private final Handler         mMainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService mExecutor    = Executors.newSingleThreadExecutor();
    private volatile EmvCardReader.CardData mCardData          = null;
    private volatile boolean                mPaymentInProgress = false;
    private int mSelectedMccIndex = 0;

    // ── Lifecycle ─────────────────────────────────────────────────────────

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(R.layout.activity_main);

        mPrefs = getSharedPreferences("pos_prefs", MODE_PRIVATE);
        bindViews();
        setupCurrencySpinner();
        setupMccGrid();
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
        mccGrid         = findViewById(R.id.mccGrid);
        tvTapStatus     = findViewById(R.id.tvTapStatus);
        tvCardInfo      = findViewById(R.id.tvCardInfo);
        tvResult        = findViewById(R.id.tvResult);
        tvTxnId         = findViewById(R.id.tvTxnId);
        resultCard      = findViewById(R.id.resultCard);
        btnCharge       = findViewById(R.id.btnCharge);
        btnScanReader   = findViewById(R.id.btnScanReader);
        tvLog           = findViewById(R.id.tvLog);
        tvLog.setMovementMethod(new ScrollingMovementMethod());
    }

    // ── Currency spinner ──────────────────────────────────────────────────

    private void setupCurrencySpinner() {
        String[] currencies = getResources().getStringArray(R.array.currency_codes);
        ArrayAdapter<String> a = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_item, currencies);
        a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinnerCurrency.setAdapter(a);
        String saved = mPrefs.getString(getString(R.string.pref_currency), "AED");
        for (int i = 0; i < currencies.length; i++)
            if (currencies[i].equals(saved)) { spinnerCurrency.setSelection(i); break; }
    }

    // ── MCC grid — all business types visible as tappable chips ──────────

    private void setupMccGrid() {
        String[] mccCodes  = getResources().getStringArray(R.array.mcc_codes);
        String[] mccLabels = getResources().getStringArray(R.array.mcc_labels);

        // Restore saved MCC
        String savedMcc = mPrefs.getString(getString(R.string.pref_mcc), PrimestackApi.DEFAULT_MCC);
        for (int i = 0; i < mccCodes.length; i++)
            if (mccCodes[i].equals(savedMcc)) { mSelectedMccIndex = i; break; }

        // Also keep the hidden spinner in sync (used by selectedMcc())
        ArrayAdapter<String> sa = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_item, mccLabels);
        spinnerMcc.setAdapter(sa);
        spinnerMcc.setSelection(mSelectedMccIndex);

        int dp4  = dp(4);
        int dp8  = dp(8);
        int dp6  = dp(6);

        mccGrid.removeAllViews();

        for (int i = 0; i < mccLabels.length; i++) {
            final int idx = i;

            // Outer frame for padding / margin
            FrameLayout chip = new FrameLayout(this);
            GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
            lp.width  = 0;
            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            lp.columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1, 1f);
            lp.rowSpec    = GridLayout.spec(GridLayout.UNDEFINED, 1f);
            lp.setMargins(dp4, dp4, dp4, dp4);
            chip.setLayoutParams(lp);

            // Inner text view
            TextView tv = new TextView(this);
            tv.setText(mccLabels[i]);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            tv.setGravity(Gravity.CENTER);
            tv.setPadding(dp8, dp6, dp8, dp6);
            tv.setTypeface(null, Typeface.NORMAL);
            tv.setLines(2);
            tv.setMinLines(2);

            if (i == mSelectedMccIndex) {
                tv.setBackgroundColor(Color.parseColor("#2563EB"));
                tv.setTextColor(Color.WHITE);
                tv.setTypeface(null, Typeface.BOLD);
            } else {
                tv.setBackgroundColor(Color.parseColor("#1E293B"));
                tv.setTextColor(Color.parseColor("#94A3B8"));
            }

            chip.addView(tv);
            chip.setOnClickListener(v -> selectMcc(idx));
            mccGrid.addView(chip);
        }
    }

    private void selectMcc(int idx) {
        String[] mccCodes = getResources().getStringArray(R.array.mcc_codes);

        mSelectedMccIndex = idx;
        spinnerMcc.setSelection(idx);
        mPrefs.edit().putString(getString(R.string.pref_mcc), mccCodes[idx]).apply();

        // Refresh chip colours
        int dp6 = dp(6);
        int dp8 = dp(8);
        for (int i = 0; i < mccGrid.getChildCount(); i++) {
            FrameLayout chip = (FrameLayout) mccGrid.getChildAt(i);
            TextView    tv   = (TextView) chip.getChildAt(0);
            if (i == idx) {
                tv.setBackgroundColor(Color.parseColor("#2563EB"));
                tv.setTextColor(Color.WHITE);
                tv.setTypeface(null, Typeface.BOLD);
            } else {
                tv.setBackgroundColor(Color.parseColor("#1E293B"));
                tv.setTextColor(Color.parseColor("#94A3B8"));
                tv.setTypeface(null, Typeface.NORMAL);
            }
        }
    }

    private String selectedMcc() {
        String[] codes = getResources().getStringArray(R.array.mcc_codes);
        return (mSelectedMccIndex >= 0 && mSelectedMccIndex < codes.length)
                ? codes[mSelectedMccIndex] : PrimestackApi.DEFAULT_MCC;
    }

    private int dp(int dp) {
        return Math.round(dp * getResources().getDisplayMetrics().density);
    }

    // ── Click listeners ───────────────────────────────────────────────────

    private void setupClickListeners() {
        findViewById(R.id.btnSettings).setOnClickListener(v ->
                startActivity(new Intent(this, SettingsActivity.class)));

        btnScanReader.setOnClickListener(v -> {
            setTapStatus("Scanning for USB reader...", "#F59E0B");
            mReaderManager.scanForAttachedReaders();
            Toast.makeText(this, "Scanning for USB reader — plug in ACS reader if not connected", Toast.LENGTH_LONG).show();
        });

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
                            .setNegativeButton("Cancel", null).show();
                }
            }
        });
    }

    // ── AcsReaderManager.ReaderListener ──────────────────────────────────

    @Override
    public void onReaderConnected(String readerName) {
        mMainHandler.post(() -> {
            tvReaderStatus.setText(getString(R.string.label_reader_connected));
            tvReaderStatus.setTextColor(Color.parseColor("#16A34A"));
            tvReaderName.setText(readerName);
            tvReaderName.setVisibility(View.VISIBLE);
            readerStatusDot.setBackgroundResource(R.drawable.dot_green);
            setTapStatus("Reader ready — tap card to pay", "#94A3B8");
            btnScanReader.setVisibility(View.GONE);
            log("Reader: " + readerName);
        });
    }

    @Override
    public void onReaderDisconnected() {
        mMainHandler.post(() -> {
            tvReaderStatus.setText(getString(R.string.label_reader_disconnected));
            tvReaderStatus.setTextColor(Color.parseColor("#EF4444"));
            tvReaderName.setVisibility(View.GONE);
            readerStatusDot.setBackgroundResource(R.drawable.dot_grey);
            setTapStatus("No reader — plug in ACS reader", "#EF4444");
            btnScanReader.setVisibility(View.VISIBLE);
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

            byte[] aid   = extractFirstAid(response, len);
            String brand = (aid != null) ? EmvCardReader.brandFromAid(aid) : null;

            if (aid == null) {
                String[][] fallbacks = {
                    {EmvCardReader.AID_VISA,       "Visa"},
                    {EmvCardReader.AID_MASTERCARD, "Mastercard"},
                    {EmvCardReader.AID_AMEX,       "Amex"},
                    {EmvCardReader.AID_DISCOVER,   "Discover"}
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
                tvCardInfo.setText(bf + " ****" + lf);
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

        mPrefs.edit().putString(getString(R.string.pref_currency), currency).apply();

        mExecutor.execute(() -> {
            PrimestackApi           api = new PrimestackApi(finalUrl, merchantKey);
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
            tvTxnId.setText(result.transactionId != null
                    ? result.transactionId : result.tapSessionId);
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
                ? "Tap card to pay" : "No reader — plug in ACS reader",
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