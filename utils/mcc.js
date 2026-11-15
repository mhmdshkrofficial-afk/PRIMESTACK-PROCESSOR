/**
 * Merchant Category Codes (MCC)
 *
 * An MCC is a four-digit number (ISO 18245) that classifies the merchant's
 * business type. It is carried in ISO 8583 Field 18 (Merchant Type) and passed
 * to card networks / Stripe so transactions are routed and priced correctly.
 *
 * PRIMESTACK supports a curated catalog of MCCs. 7011 — Lodging (Hotels, Motels,
 * Resorts, Central Reservation Services) — is supported for hotel/lodging
 * merchants and is the default for the POS app.
 */

// Supported merchant category codes → human-readable label
const MCC_CATALOG = {
    '7011': 'Lodging — Hotels, Motels, Resorts, Central Reservation Services',
    '4722': 'Travel Agencies and Tour Operators',
    '7512': 'Automobile Rental Agency',
    '4111': 'Transportation — Suburban and Local Commuter Passenger',
    '5812': 'Eating Places, Restaurants',
    '5814': 'Fast Food Restaurants',
    '5541': 'Service Stations (with or without ancillary services)',
    '5311': 'Department Stores',
    '5411': 'Grocery Stores, Supermarkets',
    '5912': 'Drug Stores, Pharmacies',
    '5999': 'Miscellaneous and Specialty Retail Stores',
};

// Hotel / lodging MCC (the primary category for the PRIMESTACK POS app)
const HOTEL_MCC = '7011';

// Fallback when neither the request nor the merchant specifies an MCC
const DEFAULT_MCC = '5999';

/**
 * Whether a value is a syntactically valid MCC (exactly four digits).
 * @param {*} mcc
 * @returns {boolean}
 */
function isValidFormat(mcc) {
    return /^\d{4}$/.test(String(mcc == null ? '' : mcc).trim());
}

/**
 * Whether the MCC is one of the curated, known categories.
 * @param {*} mcc
 * @returns {boolean}
 */
function isSupported(mcc) {
    return Object.prototype.hasOwnProperty.call(MCC_CATALOG, String(mcc == null ? '' : mcc).trim());
}

/**
 * Human-readable label for an MCC. Unknown codes get a generic label.
 * @param {*} mcc
 * @returns {string}
 */
function getLabel(mcc) {
    const code = String(mcc == null ? '' : mcc).trim();
    return MCC_CATALOG[code] || 'Unknown Merchant Category';
}

/**
 * Resolve an MCC to a usable four-digit code, falling back to the supplied
 * default (or the generic default) when the input is missing/invalid.
 * @param {*} mcc
 * @param {string} [fallback]
 * @returns {string}
 */
function resolve(mcc, fallback = DEFAULT_MCC) {
    const code = String(mcc == null ? '' : mcc).trim();
    return isValidFormat(code) ? code : fallback;
}

/**
 * Whether an MCC represents hotel / lodging (7011).
 * @param {*} mcc
 * @returns {boolean}
 */
function isHotel(mcc) {
    return String(mcc == null ? '' : mcc).trim() === HOTEL_MCC;
}

/**
 * Catalog as an array of { code, label } for client configuration.
 * @returns {Array<{code: string, label: string}>}
 */
function list() {
    return Object.entries(MCC_CATALOG).map(([code, label]) => ({ code, label }));
}

module.exports = {
    MCC_CATALOG,
    HOTEL_MCC,
    DEFAULT_MCC,
    isValidFormat,
    isSupported,
    getLabel,
    resolve,
    isHotel,
    list,
};
