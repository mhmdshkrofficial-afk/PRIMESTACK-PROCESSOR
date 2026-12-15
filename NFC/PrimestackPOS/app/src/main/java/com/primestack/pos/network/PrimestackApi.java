package com.primestack.pos.network;

import android.util.Log;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * PrimestackApi
 *
 * Lightweight HTTP client for communicating with the PRIMESTACK Payment Processor server.
 * Uses HttpURLConnection — no third-party HTTP library needed.
 *
 * All methods are blocking and must be called from a background thread.
 */
public class PrimestackApi {

    private static final String TAG = "PrimestackApi";
    private static final int CONNECT_TIMEOUT_MS = 10_000;
    private static final int READ_TIMEOUT_MS    = 30_000;

    /** Default Merchant Category Code — Lodging / Hotels / Motels / Resorts (ISO 18245). */
    public static final String DEFAULT_MCC = "7011";

    private final String mBaseUrl;
    private final String mMerchantKey; // ps_sec_ key for /api/v1 endpoints

    public PrimestackApi(String baseUrl, String merchantKey) {
        // Strip trailing slash
        this.mBaseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.mMerchantKey = merchantKey;
    }

    // ── Result type ────────────────────────────────────────────────────────

    public static class ApiResult {
        public boolean success;
        public int httpStatus;
        public String transactionId;
        public String tapSessionId;
        public String status;           // "Approved" / "Declined"
        public String message;
        public String entryModeLabel;
        public String mcc;              // Merchant Category Code echoed back by server
        public String mccLabel;         // Human-readable MCC label
        public long processingTimeMs;
        public String rawJson;
        public String mode;             // "stripe" / "offline" / "mock_iso8583"
        public String paymentIntentId;  // present when the server created a PaymentIntent
        public String clientSecret;     // present when confirmation is still required

        @Override
        public String toString() {
            return "ApiResult{success=" + success + ", status=" + status
                    + ", txn=" + transactionId + ", msg=" + message + "}";
        }
    }

    // ── NFC tap payment ────────────────────────────────────────────────────

    /**
     * Submit an NFC tap payment to POST /api/process-nfc-payment.
     *
     * LIVE-STRIPE BEHAVIOUR: a raw PAN read from the contactless chip cannot be
     * charged — Stripe only accepts tokenised card data. The server records the
     * tap, creates a PaymentIntent, and returns paymentIntentId + clientSecret
     * with success=false (payment captured, not yet confirmed). To get a real
     * Approved status, confirm via:
     *   - completeTapPayment(paymentIntentId, walletToken) with an Apple Pay /
     *     Google Pay token, or
     *   - the clientSecret with the Stripe Android SDK PaymentLauncher.
     * Charging physical card-present taps end-to-end requires a Stripe Terminal
     * certified reader instead of the ACR122U raw-PAN flow.
     *
     * @param cardNumber   PAN or token
     * @param lastFour     Last 4 digits
     * @param cardBrand    "Visa", "Mastercard", etc.
     * @param expiry       MMYY
     * @param amount       Charge amount (major units, e.g. 12.50)
     * @param currency     ISO 4217 code (e.g. "AED")
     * @param entryMethod  "nfc" | "msd" | "apple_pay" | "google_pay"
     * @param terminalId   POS terminal identifier
     * @param cryptogram   EMV Application Cryptogram (hex), may be null
     * @param mcc          Merchant Category Code (e.g. "7011" = hotel/lodging)
     */
    public ApiResult processNfcPayment(
            String cardNumber,
            String lastFour,
            String cardBrand,
            String expiry,
            double amount,
            String currency,
            String entryMethod,
            String terminalId,
            String cryptogram,
            String mcc
    ) {
        try {
            JSONObject body = new JSONObject();
            body.put("cardNumber",  cardNumber);
            body.put("lastFour",    lastFour);
            body.put("cardBrand",   cardBrand);
            body.put("expiry",      expiry != null ? expiry : "");
            body.put("amount",      amount);
            body.put("currency",    currency);
            body.put("entryMethod", entryMethod != null ? entryMethod : "nfc");
            body.put("mcc",         (mcc != null && !mcc.isEmpty()) ? mcc : DEFAULT_MCC);
            if (terminalId != null) body.put("terminalId", terminalId);
            if (cryptogram  != null) body.put("cryptogram", cryptogram);

            return post("/api/process-nfc-payment", body);

        } catch (Exception e) {
            Log.e(TAG, "processNfcPayment error", e);
            ApiResult r = new ApiResult();
            r.success = false;
            r.message = e.getMessage();
            return r;
        }
    }

    /**
     * Submit via /api/v1/charge (merchant-key authenticated path).
     * Use this when the POS app has a ps_sec_ key.
     */
    public ApiResult chargeViaV1(
            String cardLast4,
            String cardBrand,
            String expiry,
            double amount,
            String currency,
            String entryMethod,
            String terminalId,
            String offlineRef,
            String mcc
    ) {
        try {
            JSONObject body = new JSONObject();
            body.put("card_last4",    cardLast4);
            body.put("card_brand",    cardBrand);
            body.put("card_expiry",   expiry != null ? expiry : "");
            body.put("amount",        amount);
            body.put("currency",      currency);
            body.put("entry_mode",    entryMethod);
            body.put("mcc",           (mcc != null && !mcc.isEmpty()) ? mcc : DEFAULT_MCC);
            if (terminalId != null)  body.put("terminal_id",  terminalId);
            if (offlineRef  != null) body.put("offline_ref",  offlineRef);

            return postWithMerchantKey("/api/v1/charge", body);

        } catch (Exception e) {
            Log.e(TAG, "chargeViaV1 error", e);
            ApiResult r = new ApiResult();
            r.success = false;
            r.message = e.getMessage();
            return r;
        }
    }

    /**
     * Submit an Apple Pay / Google Pay wallet tap for immediate approval.
     *
     * The token is a Stripe wallet token (tok_...) produced by the device wallet
     * (Google Pay / Apple Pay) — NOT a raw PAN. The server confirms the
     * PaymentIntent with it and returns a real Approved/Declined status.
     *
     * @param walletToken Stripe token from the device wallet
     * @param lastFour     Last 4 digits of the wallet card (for display)
     * @param cardBrand    "Visa", "Mastercard", etc.
     * @param amount       Charge amount (major units)
     * @param currency     ISO 4217 code
     * @param entryMethod  "apple_pay" | "google_pay"
     * @param terminalId   POS terminal identifier
     * @param mcc          Merchant Category Code
     */
    public ApiResult submitWalletTap(
            String walletToken,
            String lastFour,
            String cardBrand,
            double amount,
            String currency,
            String entryMethod,
            String terminalId,
            String mcc
    ) {
        try {
            JSONObject body = new JSONObject();
            body.put("token",       walletToken);
            body.put("walletToken", walletToken);
            body.put("lastFour",    lastFour != null ? lastFour : "0000");
            body.put("cardBrand",   cardBrand != null ? cardBrand : "Card");
            body.put("amount",      amount);
            body.put("currency",    currency);
            body.put("entryMethod", entryMethod != null ? entryMethod : "google_pay");
            body.put("mcc",         (mcc != null && !mcc.isEmpty()) ? mcc : DEFAULT_MCC);
            if (terminalId != null) body.put("terminalId", terminalId);

            return post("/api/process-nfc-payment", body);

        } catch (Exception e) {
            Log.e(TAG, "submitWalletTap error", e);
            ApiResult r = new ApiResult();
            r.success = false;
            r.message = e.getMessage();
            return r;
        }
    }

    /**
     * Complete a tap payment whose PaymentIntent was already created.
     *
     * Use after /api/process-nfc-payment or /api/v1/charge returned a
     * paymentIntentId + clientSecret: obtain the wallet token, then confirm
     * server-side through this endpoint.
     */
    public ApiResult completeTapPayment(String paymentIntentId, String walletToken) {
        try {
            JSONObject body = new JSONObject();
            body.put("paymentIntentId", paymentIntentId);
            body.put("walletToken",     walletToken);

            return post("/api/complete-tap-payment", body);

        } catch (Exception e) {
            Log.e(TAG, "completeTapPayment error", e);
            ApiResult r = new ApiResult();
            r.success = false;
            r.message = e.getMessage();
            return r;
        }
    }

    /**
     * GET /api/info — quick connectivity test.
     */
    public ApiResult testConnection() {
        try {
            String raw = get("/api/info");
            ApiResult r = new ApiResult();
            r.success    = raw != null;
            r.httpStatus = 200;
            r.rawJson    = raw;
            r.message    = r.success ? "Connected ✓" : "No response";
            return r;
        } catch (Exception e) {
            ApiResult r = new ApiResult();
            r.success = false;
            r.message = e.getMessage();
            return r;
        }
    }

    // ── Internal HTTP helpers ──────────────────────────────────────────────

    private ApiResult post(String path, JSONObject body) throws IOException {
        return doPost(path, body, null);
    }

    private ApiResult postWithMerchantKey(String path, JSONObject body) throws IOException {
        return doPost(path, body, mMerchantKey);
    }

    private ApiResult doPost(String path, JSONObject body, String authKey) throws IOException {
        URL url = new URL(mBaseUrl + path);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setRequestMethod("POST");
        conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
        conn.setRequestProperty("Accept", "application/json");
        if (authKey != null && !authKey.isEmpty()) {
            // Server reads x-api-key (also accepts x-publishable-key / x-secret-key)
            conn.setRequestProperty("x-api-key", authKey);
        }
        conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
        conn.setReadTimeout(READ_TIMEOUT_MS);
        conn.setDoOutput(true);

        byte[] bodyBytes = body.toString().getBytes(StandardCharsets.UTF_8);
        try (OutputStream os = conn.getOutputStream()) {
            os.write(bodyBytes);
        }

        return parseResponse(conn);
    }

    private String get(String path) throws IOException {
        URL url = new URL(mBaseUrl + path);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setRequestMethod("GET");
        conn.setRequestProperty("Accept", "application/json");
        conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
        conn.setReadTimeout(READ_TIMEOUT_MS);

        int code = conn.getResponseCode();
        if (code == 200) {
            return readStream(conn);
        }
        return null;
    }

    private ApiResult parseResponse(HttpURLConnection conn) throws IOException {
        ApiResult result = new ApiResult();
        result.httpStatus = conn.getResponseCode();

        String raw;
        if (result.httpStatus >= 200 && result.httpStatus < 300) {
            raw = readStream(conn);
        } else {
            raw = readErrorStream(conn);
        }
        result.rawJson = raw;

        try {
            JSONObject json = new JSONObject(raw);
            result.success        = json.optBoolean("success", false);
            result.transactionId  = json.optString("transactionId", null);
            result.tapSessionId   = json.optString("tapSessionId", null);
            result.status         = json.optString("status", null);
            result.message        = json.optString("message", null);
            result.entryModeLabel = json.optString("entryModeLabel", null);
            result.mcc            = json.optString("mcc", null);
            result.mccLabel       = json.optString("mccLabel", null);
            result.processingTimeMs = json.optLong("processingTimeMs", 0);
            result.mode            = json.optString("mode", null);
            result.paymentIntentId = json.optString("paymentIntentId", null);
            result.clientSecret    = json.optString("clientSecret", null);
        } catch (Exception e) {
            result.success = false;
            result.message = "Parse error: " + e.getMessage();
            Log.w(TAG, "Failed to parse JSON response: " + raw);
        }

        Log.d(TAG, "Response [" + result.httpStatus + "]: " + result);
        return result;
    }

    private String readStream(HttpURLConnection conn) throws IOException {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) sb.append(line);
        }
        return sb.toString();
    }

    private String readErrorStream(HttpURLConnection conn) {
        try {
            if (conn.getErrorStream() == null) return "";
            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(conn.getErrorStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) sb.append(line);
            }
            return sb.toString();
        } catch (IOException e) {
            return "";
        }
    }
}
