package com.primestack.pos.ui;

import android.app.PendingIntent;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.nfc.NfcAdapter;
import android.nfc.Tag;
import android.nfc.tech.IsoDep;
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
import java.util.Arrays;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * MainActivity — PRIMESTACK POS Terminal
 *
 * Supports two NFC modes:
 *  1. Phone built-in NFC  — customer taps card directly on phone
 *  2. ACS USB reader      — customer taps card on external ACR122U reader
 *
 * Phone NFC is used automatically when available.
 * USB reader is used when plugged in via OTG.
 */
public class MainActivity extends AppCompatActivity implements AcsReaderManager.ReaderListener {

    private static final String TAG            = "POS";
    private static final int    RESET_DELAY_MS = 5000;

    // ── Views ─────────────────────────────────────────────────────────────
    private TextView tvReaderStatus, tvReaderName, tvTapStatus, tvCardInfo,
                     tvResult, tvTxnId, tvLog;
    private View     readerStatusDot, resultCard;
    private com.google.android.material.textfield.TextInputEditText etAmount;
    private Spinner  spinnerCurrency, spinnerMcc;
    private GridLayout mccGrid;
    private com.google.android.material.button.MaterialButton btnCharge, btnScanReader;

    // ── NFC (phone built-in) ───────────────────────────────────────────────
    private NfcAdapter mNfcAdapter;
    private PendingIntent mNfcPendingIntent;

    // ── State ──────────────────────────────────────────────────────────────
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
        initPhoneNfc();

        // USB reader manager (works alongside phone NFC)
        mReaderManager = AcsReaderManager.getInstance(this);
        mReaderManager.setListener(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        mReaderManager.registerReceiver();
        // Enable phone NFC foreground dispatch
        if (mNfcAdapter != null && mNfcAdapter.isEnabled()) {
            mNfcAdapter.enableForegroundDispatch(this, mNfcPendingIntent, null, null);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (mNfcAdapter != null) {
            mNfcAdapter.disableForegroundDispatch(this);
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        mReaderManager.unregisterReceiver();
        mExecutor.shutdown();
    }

    // Handle NFC tag discovered via phone NFC
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        String action = intent.getAction();
        if (NfcAdapter.ACTION_TECH_DISCOVERED.equals(action)
                || NfcAdapter.ACTION_TAG_DISCOVERED.equals(action)) {
            Tag tag = intent.getParcelableExtra(NfcAdapter.EXTRA_TAG);
            if (tag != null) {
                handlePhoneNfcTag(tag);
            }
        }
    }

    // ── Phone NFC init ─────────────────────────────────────────────────────

    private void initPhoneNfc() {
        mNfcAdapter = NfcAdapter.getDefaultAdapter(this);
        if (mNfcAdapter == null) {
            log("Phone NFC: not available");
            return;
        }
        if (!mNfcAdapter.isEnabled()) {
            log("Phone NFC: disabled in settings");
            Toast.makeText(this, "Enable NFC in phone settings for tap payments", Toast.LENGTH_LONG).show();
        } else {
            log("Phone NFC: ready");
            // Update status to show phone NFC is available
            tvReaderStatus.setText("Phone NFC ready — tap card to phone");
            tvReaderStatus.setTextColor(Color.parseColor("#16A34A"));
            readerStatusDot.setBackgroundResource(R.drawable.dot_green);
            setTapStatus("Tap card directly on phone", "#94A3B8");
            btnScanReader.setVisibility(View.GONE);
        }

        // Pending intent for foreground dispatch
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE;
        mNfcPendingIntent = PendingIntent.getActivity(
                this, 0,
                new Intent(this, getClass()).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                flags);
    }

    // ── Handle card tap via phone NFC ──────────────────────────────────────

    private void handlePhoneNfcTag(Tag tag) {
        if (mPaymentInProgress) return;

        mMainHandler.post(() -> {
            setTapStatus("Reading card…", "#F59E0B");
            tvCardInfo.setVisibility(View.GONE);
            resultCard.setVisibility(View.GONE);
            log("Card tapped on phone NFC");
        });

        mExecutor.execute(() -> {
            IsoDep isoDep = IsoDep.get(tag);
            if (isoDep == null) {
                postError("Card not supported — use a contactless payment card");
                return;
            }
            try {
                isoDep.connect();
                isoDep.setTimeout(5000);
                readEmvFromIsoDep(isoDep);
            } catch (Exception e) {
                Log.e(TAG, "Phone NFC read error", e);
                postError("Could not read card — tap again");
            } finally {
                try { isoDep.close(); } catch (Exception ignored) {}
            }
        });
    }

    private void readEmvFromIsoDep(IsoDep isoDep) throws Exception {
        // SELECT PPSE
        byte[] resp = isoDep.transceive(EmvCardReader.SELECT_PPSE);
        if (!EmvCardReader.isSuccess(resp, resp.length)) {
            postError("PPSE failed — try again"); return;
        }

        byte[] aid   = extractFirstAid(resp, resp.length);
        String brand = (aid != null) ? EmvCardReader.brandFromAid(aid) : null;

        // Fallback AIDs
        if (aid == null) {
            String[][] fallbacks = {
                {EmvCardReader.AID_VISA,       "Visa"},
                {EmvCardReader.AID_MASTERCARD, "Mastercard"},
                {EmvCardReader.AID_AMEX,       "Amex"},
                {EmvCardReader.AID_DISCOVER,   "Discover"}
            };
            for (String[] fb : fallbacks) {
                byte[] r = isoDep.transceive(EmvCardReader.buildSelectAid(EmvCardReader.hexToBytes(fb[0])));
                if (EmvCardReader.isSuccess(r, r.length)) {
                    aid = EmvCardReader.hexToBytes(fb[0]); brand = fb[1]; break;
                }
            }
        }
        if (aid == null) { postError("No payment app on card"); return; }

        // SELECT AID
        resp = isoDep.transceive(EmvCardReader.buildSelectAid(aid));
        if (!EmvCardReader.isSuccess(resp, resp.length)) { postError("AID select failed"); return; }
        log("AID: " + brand);

        // GET PROCESSING OPTIONS
        resp = isoDep.transceive(EmvCardReader.GET_PROCESSING_OPTIONS);
        if (!EmvCardReader.isSuccess(resp, resp.length)) { postError("GPO failed"); return; }

        // Accumulate TLV
        byte[] allTlv = new byte[8192];
        int total = 0;
        System.arraycopy(resp, 0, allTlv, 0, resp.length); total += resp.length;

        for (int sfi = 1; sfi <= 10; sfi++) {
            for (int rec = 1; rec <= 8; rec++) {
                try {
                    byte[] rr = isoDep.transceive(EmvCardReader.buildReadRecord(sfi, rec));
                    if (rr == null || rr.length < 2 || !EmvCardReader.isSuccess(rr, rr.length)) break;
                    if (total + rr.length <= allTlv.length) {
                        System.arraycopy(rr, 0, allTlv, total, rr.length); total += rr.length;
                    }
                } catch (Exception e) { break; }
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
    }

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

    // ── Spinners ──────────────────────────────────────────────────────────

    private void setupCurrencySpinner() {
        String[] currencies = getResources().getStringArray(R.array.currency_codes);
        ArrayAdapter<String> a = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, currencies);
        a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinnerCurrency.setAdapter(a);
        String saved = mPrefs.getString(getString(R.string.pref_currency), "AED");
        for (int i = 0; i < currencies.length; i++)
            if (currencies[i].equals(saved)) { spinnerCurrency.setSelection(i); break; }
    }

    private void setupMccGrid() {
        String[] mccCodes  = getResources().getStringArray(R.array.mcc_codes);
        String[] mccLabels = getResources().getStringArray(R.array.mcc_labels);

        String savedMcc = mPrefs.getString(getString(R.string.pref_mcc), PrimestackApi.DEFAULT_MCC);
        for (int i = 0; i < mccCodes.length; i++)
            if (mccCodes[i].equals(savedMcc)) { mSelectedMccIndex = i; break; }

        ArrayAdapter<String> sa = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, mccLabels);
        spinnerMcc.setAdapter(sa);
        spinnerMcc.setSelection(mSelectedMccIndex);

        mccGrid.removeAllViews();
        for (int i = 0; i < mccLabels.length; i++) {
            final int idx = i;
            FrameLayout chip = new FrameLayout(this);
            GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
            lp.width = 0; lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            lp.columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1, 1f);
            lp.rowSpec    = GridLayout.spec(GridLayout.UNDEFINED, 1f);
            lp.setMargins(dp(4), dp(4), dp(4), dp(4));
            chip.setLayoutParams(lp);

            TextView tv = new TextView(this);
            tv.setText(mccLabels[i]);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            tv.setGravity(Gravity.CENTER);
            tv.setPadding(dp(8), dp(6), dp(8), dp(6));
            tv.setLines(2); tv.setMinLines(2);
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
        for (int i = 0; i < mccGrid.getChildCount(); i++) {
            TextView tv = (TextView) ((FrameLayout) mccGrid.getChildAt(i)).getChildAt(0);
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

        btnCharge.setOnClickListener(v -> {
            if (mCardData != null && !mPaymentInProgress) processPayment();
        });

        findViewById(R.id.tapArea).setOnClickListener(v -> resetForNextTap());

        btnScanReader.setOnClickListener(v -> {
            mReaderManager.scanForAttachedReaders();
            Toast.makeText(this, "Scanning for USB reader…", Toast.LENGTH_SHORT).show();
        });
    }

    private void setupBackPress() {
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() {
                if (mPaymentInProgress) {
                    Toast.makeText(MainActivity.this, "Payment in progress — please wait", Toast.LENGTH_SHORT).show();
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

    // ── AcsReaderManager.ReaderListener (USB reader) ──────────────────────

    @Override
    public void onReaderConnected(String readerName) {
        mMainHandler.post(() -> {
            tvReaderStatus.setText("USB Reader: " + readerName);
            tvReaderStatus.setTextColor(Color.parseColor("#16A34A"));
            tvReaderName.setText(readerName);
            tvReaderName.setVisibility(View.VISIBLE);
            readerStatusDot.setBackgroundResource(R.drawable.dot_green);
            setTapStatus("Tap card on USB reader", "#94A3B8");
            btnScanReader.setVisibility(View.GONE);
            log("USB Reader: " + readerName);
        });
    }

    @Override
    public void onReaderDisconnected() {
        mMainHandler.post(() -> {
            // Fall back to phone NFC if available
            if (mNfcAdapter != null && mNfcAdapter.isEnabled()) {
                tvReaderStatus.setText("Phone NFC ready");
                tvReaderStatus.setTextColor(Color.parseColor("#16A34A"));
                readerStatusDot.setBackgroundResource(R.drawable.dot_green);
                setTapStatus("Tap card directly on phone", "#94A3B8");
                btnScanReader.setVisibility(View.GONE);
            } else {
                tvReaderStatus.setText(getString(R.string.label_reader_disconnected));
                tvReaderStatus.setTextColor(Color.parseColor("#EF4444"));
                readerStatusDot.setBackgroundResource(R.drawable.dot_grey);
                setTapStatus("No reader — plug in ACS reader or enable NFC", "#EF4444");
                btnScanReader.setVisibility(View.VISIBLE);
            }
            tvReaderName.setVisibility(View.GONE);
            mCardData = null;
            btnCharge.setEnabled(false);
            log("USB Reader disconnected");
        });
    }

    @Override
    public void onCardPresented(int slotNum) {
        mMainHandler.post(() -> {
            setTapStatus("Reading card…", "#F59E0B");
            tvCardInfo.setVisibility(View.GONE);
            resultCard.setVisibility(View.GONE);
        });
        mExecutor.execute(() -> readEmvFromUsb(slotNum));
    }

    @Override public void onCardRemoved(int slotNum) {
        mMainHandler.post(() -> {
            if (!mPaymentInProgress) setTapStatus("Card removed — tap again", "#94A3B8");
        });
    }

    @Override public void onError(String message) {
        mMainHandler.post(() -> { setTapStatus("Error: " + message, "#EF4444"); log("ERROR: " + message); });
    }

    // ── EMV read via USB reader ───────────────────────────────────────────

    private void readEmvFromUsb(int slotNum) {
        byte[] response = new byte[258];
        int len;
        try {
            byte[] atr = mReaderManager.powerOn(slotNum);
            if (atr == null) { postError("Failed to power on card"); return; }

            len = mReaderManager.transmit(slotNum, EmvCardReader.SELECT_PPSE, response);
            if (len < 0 || !EmvCardReader.isSuccess(response, len)) { postError("PPSE failed — tap again"); return; }

            byte[] aid   = extractFirstAid(response, len);
            String brand = (aid != null) ? EmvCardReader.brandFromAid(aid) : null;

            if (aid == null) {
                String[][] fallbacks = {
                    {EmvCardReader.AID_VISA, "Visa"}, {EmvCardReader.AID_MASTERCARD, "Mastercard"},
                    {EmvCardReader.AID_AMEX, "Amex"}, {EmvCardReader.AID_DISCOVER, "Discover"}
                };
                for (String[] fb : fallbacks) {
                    byte[] fbAid = EmvCardReader.hexToBytes(fb[0]);
                    int r = mReaderManager.transmit(slotNum, EmvCardReader.buildSelectAid(fbAid), response);
                    if (r > 0 && EmvCardReader.isSuccess(response, r)) { aid = fbAid; brand = fb[1]; break; }
                }
            }
            if (aid == null) { postError("No payment app on card"); return; }

            len = mReaderManager.transmit(slotNum, EmvCardReader.buildSelectAid(aid), response);
            if (len < 0 || !EmvCardReader.isSuccess(response, len)) { postError("AID select failed"); return; }

            len = mReaderManager.transmit(slotNum, EmvCardReader.GET_PROCESSING_OPTIONS, response);
            if (len < 0 || !EmvCardReader.isSuccess(response, len)) { postError("GPO failed"); return; }

            byte[] allTlv = new byte[8192]; int total = 0;
            if (len > 0) { System.arraycopy(response, 0, allTlv, 0, len); total = len; }

            for (int sfi = 1; sfi <= 10; sfi++) {
                for (int rec = 1; rec <= 8; rec++) {
                    int rl = mReaderManager.transmit(slotNum, EmvCardReader.buildReadRecord(sfi, rec), response);
                    if (rl < 2 || !EmvCardReader.isSuccess(response, rl)) break;
                    if (total + rl <= allTlv.length) { System.arraycopy(response, 0, allTlv, total, rl); total += rl; }
                }
            }

            EmvCardReader.CardData card = EmvCardReader.parseCardData(allTlv, total, brand);
            if (card.pan == null) { postError("Could not read card — tap again"); return; }

            mCardData = card;
            final String bf = (brand != null) ? brand : "Card";
            final String lf = card.lastFour;
            log("USB Card: " + bf + " ****" + lf);
            mMainHandler.post(() -> {
                setTapStatus("Card ready — press Charge", "#16A34A");
                tvCardInfo.setText(bf + " ****" + lf);
                tvCardInfo.setVisibility(View.VISIBLE);
                btnCharge.setEnabled(true);
                btnCharge.setText("Charge " + bf + " ****" + lf);
            });
        } catch (Exception e) {
            Log.e(TAG, "USB EMV error", e);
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

        String serverUrl = mPrefs.getString(getString(R.string.pref_server_url), BuildConfig.SERVER_BASE_URL);
        final String currency    = (String) spinnerCurrency.getSelectedItem();
        final String mcc         = selectedMcc();
        final String merchantKey = mPrefs.getString(getString(R.string.pref_merchant_key), "");
        final String terminalId  = mPrefs.getString(getString(R.string.pref_terminal_id), "TERM_POS_001");
        final EmvCardReader.CardData card = mCardData;
        final double finalAmount = amount;
        final String finalUrl    = serverUrl;

        mPaymentInProgress = true;
        btnCharge.setEnabled(false);
        setTapStatus("Processing…", "#F59E0B");
        resultCard.setVisibility(View.GONE);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        mPrefs.edit().putString(getString(R.string.pref_currency), currency).apply();

        mExecutor.execute(() -> {
            PrimestackApi api = new PrimestackApi(finalUrl, merchantKey);
            PrimestackApi.ApiResult res = api.processNfcPayment(
                    card.pan, card.lastFour, card.cardBrand, card.expiry,
                    finalAmount, currency, card.entryMethod, terminalId, card.cryptogram, mcc);
            mMainHandler.post(() -> showResult(res, finalAmount, currency));
        });
    }

    // ── Result display ────────────────────────────────────────────────────

    private void showResult(PrimestackApi.ApiResult result, double amount, String currency) {
        mPaymentInProgress = false;
        resultCard.setVisibility(View.VISIBLE);

        if (result.success) {
            tvResult.setText("✓  " + currency + " " + String.format(Locale.US, "%.2f", amount) + "  APPROVED");
            tvResult.setTextColor(Color.parseColor("#16A34A"));
            tvTxnId.setText(result.transactionId != null ? result.transactionId : result.tapSessionId);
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

        boolean phoneNfcReady = mNfcAdapter != null && mNfcAdapter.isEnabled();
        boolean usbReady      = mReaderManager.isConnected();

        if (usbReady)         setTapStatus("Tap card on USB reader", "#94A3B8");
        else if (phoneNfcReady) setTapStatus("Tap card directly on phone", "#94A3B8");
        else                  setTapStatus("No reader — plug in ACS reader or enable NFC", "#EF4444");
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