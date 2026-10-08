//! UPI *app* push notification corpus. Bank SMS lives in `parity.rs`; these
//! are the in-app notification strings GPay / PhonePe / Paytm / Amazon Pay /
//! BHIM / CRED show on Android, asserted in paise. 2026-09-20 snapshot of
//! live formats; notification text differs from bank SMS (no sender
//! shortcode, no account mask, wallet balance lines instead of avail-bal).

use kharcha_core::{parse_upi_notification, ParsedPayment};

fn parsed(text: &str) -> ParsedPayment {
    parse_upi_notification(text).unwrap_or_else(|| panic!("expected payment: {text}"))
}

// ---------------------------------------------------------------------------
// Google Pay (GPay)
// ---------------------------------------------------------------------------

#[test]
fn gpay_sent_notification() {
    for (text, amount, merchant) in [
        ("Sent! ₹200.00 to Swiggy", 20000, "Swiggy"),
        ("Money sent · ₹150 · Zomato · UPI Ref 123456789012", 15000, "Zomato"),
        ("You sent ₹350 to Uber via UPI", 35000, "Uber"),
        ("₹200.00 sent to Aakash Gupta", 20000, "Aakash Gupta"),
        ("Sent! ₹84 to BigBasket", 8400, "BigBasket"),
    ] {
        let p = parsed(text);
        assert_eq!(p.amount_paise, amount, "amount: {text}");
        assert_eq!(p.merchant, merchant, "merchant: {text}");
        assert!(!p.is_income, "not income: {text}");
    }
}

#[test]
fn gpay_received_notification() {
    for (text, amount, merchant) in [
        ("Received! ₹500.00 from Akash", 50000, "Akash"),
        ("Money received · ₹250 · Priya · UPI Ref 987654321012", 25000, "Priya"),
        ("You received ₹400 from Ramesh Kumar", 40000, "Ramesh Kumar"),
        ("Received! ₹35 from Pooja", 3500, "Pooja"),
    ] {
        let p = parsed(text);
        assert_eq!(p.amount_paise, amount, "amount: {text}");
        assert_eq!(p.merchant, merchant, "merchant: {text}");
        assert!(p.is_income, "income: {text}");
    }
}

// ---------------------------------------------------------------------------
// PhonePe
// ---------------------------------------------------------------------------

#[test]
fn phonepe_debit_notification() {
    for (text, amount, merchant) in [
        (
            "Debited ₹1,250.00 from your bank account for PhonePe payment to Swiggy",
            125000,
            "Swiggy",
        ),
        ("Payment of ₹450 to BigBazaar Successful", 45000, "BigBazaar"),
        ("₹200 sent to Swiggy. Your PhonePe balance is now ₹800.00", 20000, "Swiggy"),
        ("Money debited: ₹320 to Zomato", 32000, "Zomato"),
        ("Paid ₹150 to jio_recharge@ybl using PhonePe", 15000, "Jio"),
    ] {
        let p = parsed(text);
        assert_eq!(p.amount_paise, amount, "amount: {text}");
        assert_eq!(p.merchant, merchant, "merchant: {text}");
        assert!(!p.is_income, "not income: {text}");
    }
}

#[test]
fn phonepe_credit_notification() {
    for (text, amount, merchant) in [
        ("You've received ₹500 from Suresh", 50000, "Suresh"),
        ("₹650 credited by Kiran to your account", 65000, "Kiran"),
        ("Refund of ₹250 received from Flipkart", 25000, "Flipkart"),
    ] {
        let p = parsed(text);
        assert_eq!(p.amount_paise, amount, "amount: {text}");
        assert_eq!(p.merchant, merchant, "merchant: {text}");
        assert!(p.is_income, "income: {text}");
    }
}

#[test]
fn phonepe_wallet_balance_extracted() {
    let p = parsed("You've received ₹500 from Akash. Your PhonePe balance is now ₹1,000");
    assert_eq!(p.amount_paise, 50000);
    assert_eq!(p.merchant, "Akash");
    assert_eq!(p.balance_paise, Some(100000));
}

// ---------------------------------------------------------------------------
// Paytm
// ---------------------------------------------------------------------------

#[test]
fn paytm_debit_notification() {
    for (text, amount, merchant) in [
        (
            "Payment of ₹350 to Swiggy is successful. Ref No. 123456789012",
            35000,
            "Swiggy",
        ),
        (
            "Your Paytm payment of ₹250 to Uber was successful. Txn ID 1234567890123456",
            25000,
            "Uber",
        ),
        ("₹1,200 paid to Starbucks. Ref No. 111122223333", 120000, "Starbucks"),
        ("Payment of ₹89 to Indian Oil successful. UTR 987654321012", 8900, "Indian Oil"),
    ] {
        let p = parsed(text);
        assert_eq!(p.amount_paise, amount, "amount: {text}");
        assert_eq!(p.merchant, merchant, "merchant: {text}");
        assert!(!p.is_income, "not income: {text}");
    }
}

#[test]
fn paytm_credit_notification() {
    for (text, amount, merchant) in [
        ("₹500 received from Akash. Ref No. 987654321012", 50000, "Akash"),
        ("Cashback of ₹50 credited to your Paytm wallet", 5000, "Paytm"),
        ("Refund of ₹1,450 from Amazon processed to your bank", 145000, "Amazon"),
    ] {
        let p = parsed(text);
        assert_eq!(p.amount_paise, amount, "amount: {text}");
        assert_eq!(p.merchant, merchant, "merchant: {text}");
        assert!(p.is_income, "income: {text}");
    }
}

#[test]
fn paytm_ref_number_captured() {
    let p = parsed("Payment of ₹350 to Swiggy is successful. Ref No. 123456789012");
    assert_eq!(p.upi_ref.as_deref(), Some("123456789012"));
}

// ---------------------------------------------------------------------------
// Amazon Pay UPI
// ---------------------------------------------------------------------------

#[test]
fn amazon_pay_notifications() {
    for (text, amount, merchant) in [
        (
            "You've sent ₹200 to Swiggy via Amazon Pay UPI. UPI Ref: 123456789012",
            20000,
            "Swiggy",
        ),
        (
            "Received ₹400 from Ramesh via Amazon Pay UPI. UPI Ref: 987654321012",
            40000,
            "Ramesh",
        ),
        (
            "Your order payment of ₹499 to Amazon was successful",
            49900,
            "Amazon",
        ),
        ("₹75 sent to Metro Bazaar via Amazon Pay UPI", 7500, "Metro Bazaar"),
    ] {
        let p = parsed(text);
        assert_eq!(p.amount_paise, amount, "amount: {text}");
        assert_eq!(p.merchant, merchant, "merchant: {text}");
        let income = matches!(text, s if s.contains("Received") || s.contains("received"));
        assert_eq!(p.is_income, income, "direction: {text}");
        if text.contains("UPI Ref") {
            assert!(p.upi_ref.is_some(), "ref: {text}");
        }
    }
}

// ---------------------------------------------------------------------------
// BHIM
// ---------------------------------------------------------------------------

#[test]
fn bhim_notifications() {
    for (text, amount, merchant) in [
        (
            "₹300 paid to Swiggy successfully. UPI Ref 123456789012",
            30000,
            "Swiggy",
        ),
        ("You have paid ₹600 to Kiran. UPI Ref 456789012345", 60000, "Kiran"),
        ("₹150 sent to Rajesh Yadav via BHIM UPI", 15000, "Rajesh Yadav"),
        (
            "Received ₹2,000 from Mohan. UPI Ref 654321098765",
            200000,
            "Mohan",
        ),
    ] {
        let p = parsed(text);
        assert_eq!(p.amount_paise, amount, "amount: {text}");
        assert_eq!(p.merchant, merchant, "merchant: {text}");
        assert_eq!(p.is_income, text.contains("Received"), "direction: {text}");
    }
}

// ---------------------------------------------------------------------------
// CRED
// ---------------------------------------------------------------------------

#[test]
fn cred_notifications() {
    for (text, amount, merchant) in [
        (
            "CRED UPI: Payment of ₹1,200 at Starbucks successful. Ref 123456789012",
            120000,
            "Starbucks",
        ),
        ("₹1,200 paid to Starbucks via CRED UPI", 120000, "Starbucks"),
        (
            "Your CRED payment of ₹450 to Zepto was successful.",
            45000,
            "Zepto",
        ),
    ] {
        let p = parsed(text);
        assert_eq!(p.amount_paise, amount, "amount: {text}");
        assert_eq!(p.merchant, merchant, "merchant: {text}");
        assert!(!p.is_income, "not income: {text}");
    }
}

// ---------------------------------------------------------------------------
// Cross-app invariants
// ---------------------------------------------------------------------------

#[test]
fn notification_has_no_account_mask_or_bank() {
    for text in [
        "Sent! ₹200.00 to Swiggy",
        "You've received ₹500 from Suresh",
        "₹1,200 paid to Starbucks via CRED UPI",
    ] {
        let p = parsed(text);
        assert!(p.account_mask.is_none(), "mask: {text}");
        assert!(p.bank_name.is_none(), "bank: {text}");
    }
}

#[test]
fn notification_with_bank_and_mask_details() {
    // Google Pay with bullet mask
    let gpay = parsed("You paid ₹450.00 to Ramesh Tea Stall using State Bank of India ••••1234");
    assert_eq!(gpay.amount_paise, 45000);
    assert_eq!(gpay.merchant, "Ramesh Tea Stall");
    assert_eq!(gpay.bank_name.as_deref(), Some("State Bank of India"));
    assert_eq!(gpay.account_mask.as_deref(), Some("1234"));
    assert!(!gpay.is_income);

    // Google Pay credit with bullet mask
    let gpay_cr = parsed("₹2,500.00 received from Anita Roy. Deposited to Axis Bank ••••4321");
    assert_eq!(gpay_cr.amount_paise, 250000);
    assert_eq!(gpay_cr.merchant, "Anita Roy");
    assert_eq!(gpay_cr.bank_name.as_deref(), Some("Axis"));
    assert_eq!(gpay_cr.account_mask.as_deref(), Some("4321"));
    assert!(gpay_cr.is_income);

    // PhonePe with dash mask and UTR
    let phonepe = parsed("Payment of ₹1,299 to Swiggy successful. Debited from HDFC Bank - 5678. UTR: 429182749102");
    assert_eq!(phonepe.amount_paise, 129900);
    assert_eq!(phonepe.merchant, "Swiggy");
    assert_eq!(phonepe.bank_name.as_deref(), Some("HDFC"));
    assert_eq!(phonepe.account_mask.as_deref(), Some("5678"));
    assert_eq!(phonepe.upi_ref.as_deref(), Some("429182749102"));
    assert!(!phonepe.is_income);

    // Paytm with star mask
    let paytm = parsed("Paid ₹85 to Chai Point Money sent successfully from HDFC Bank **5678");
    assert_eq!(paytm.amount_paise, 8500);
    assert_eq!(paytm.merchant, "Chai Point");
    assert_eq!(paytm.bank_name.as_deref(), Some("HDFC"));
    assert_eq!(paytm.account_mask.as_deref(), Some("5678"));
    assert!(!paytm.is_income);

    // CRED with XX mask
    let cred = parsed("Payment of ₹3,490 to Blinkit debited from ICICI Bank XX9012 via CRED UPI");
    assert_eq!(cred.amount_paise, 349000);
    assert_eq!(cred.merchant, "Blinkit");
    assert_eq!(cred.bank_name.as_deref(), Some("ICICI"));
    assert_eq!(cred.account_mask.as_deref(), Some("9012"));
    assert!(!cred.is_income);

    // Super.money and Navi UPI
    let super_money = parsed("Super UPI: ₹220 paid to BigBasket");
    assert_eq!(super_money.amount_paise, 22000);
    assert_eq!(super_money.merchant, "BigBasket");
    assert!(!super_money.is_income);

    let navi = parsed("Paid ₹150 to Local Kirana Store via Navi UPI");
    assert_eq!(navi.amount_paise, 15000);
    assert_eq!(navi.merchant, "Local Kirana Store");
    assert!(!navi.is_income);

    // Autopay mandate debit with dash mask
    let autopay = parsed("AutoPay debit successful ₹199 debited for Netflix subscription from Kotak Bank - 1122");
    assert_eq!(autopay.amount_paise, 19900);
    assert_eq!(autopay.merchant, "Netflix");
    assert_eq!(autopay.bank_name.as_deref(), Some("Kotak"));
    assert_eq!(autopay.account_mask.as_deref(), Some("1122"));
    assert!(!autopay.is_income);

    // Real cashback credited notification
    let cb = parsed("₹12 Cashback Credited! Flat 5% cashback on your payment to Starbucks credited directly.");
    assert_eq!(cb.amount_paise, 1200);
    assert!(cb.is_income);
}

#[test]
fn promoting_and_unrelated_notifications_are_null() {
    for text in [
        "Celebrate! Flat 50% off on your next Swiggy order",
        "Your order is out for delivery from Blinkit",
        "Netflix: New season of your favourite show is here",
        "Loan offer: Get instant personal loan of Rs 5,00,000",
        // Offers, rewards, scratch cards & gamification
        "You won a scratch card! 🎁 Earn up to ₹100 on your recent payment.",
        "You just unlocked a mystery reward 🪙 Spin the wheel to win cashback on your recent UPI payment.",
        "Play CRED UPI jackpot to win ₹10,000",
        "Claim your cashback of up to ₹50 now!",
        "Special offer: Pay your electricity bill and get ₹50 back",
        "Navi Coins: 50 coins credited for your payment",
        // Collect & payment requests (NOT completed transactions)
        "Uber has requested ₹420. Approve before 15 mins to complete your ride booking.",
        "Payment request from Zomato: Zomato requested ₹389.00. Pay now or decline.",
        "Money request received from rahul@upi for ₹500",
        // Upcoming mandate reminders (NOT debited yet)
        "AutoPay scheduled: ₹199 will be debited tomorrow for Netflix",
        "Mandate reminder: ₹499 will be auto-debited on 12th Oct for Spotify",
        // Order placed & delivery status
        "Your order of ₹499 is out for delivery from Swiggy",
        "Order placed successfully for ₹650 on Zomato",
        // Prospective refunds (NOT completed)
        "Refund initiated of ₹250. Will reflect in 3-5 business days.",
        // Loans & credit limits
        "Pre-approved ₹2,00,000 Loan! Instant cash in your bank account in 2 mins.",
        "Zero paperwork loan of ₹3,00,000 waiting for you",
    ] {
        assert!(parse_upi_notification(text).is_none(), "expected null for non-transaction: {text}");
    }
}

#[test]
fn upi_lite_notification() {
    let p = parsed("UPI LITE: ₹120.00 paid to Mother Dairy. Remaining UPI LITE balance: ₹880.00.");
    assert_eq!(p.amount_paise, 12000);
    assert_eq!(p.merchant, "Mother Dairy");
    assert_eq!(p.balance_paise, Some(88000));
    assert_eq!(p.payment_method.as_deref(), Some("UPI_LITE"));
}

#[test]
fn credit_line_and_rupay_notifications() {
    let cl = parsed("Debited ₹2,450.00 from your Credit Line on UPI ending XX8912 at Zomato. Avail Limit: ₹47,550.00. Ref: 428912345678");
    assert_eq!(cl.amount_paise, 245000);
    assert_eq!(cl.merchant, "Zomato");
    assert_eq!(cl.account_mask.as_deref(), Some("8912"));
    assert_eq!(cl.payment_method.as_deref(), Some("CREDIT_LINE"));

    let rp = parsed("Alert: You've spent Rs.1,200.00 on CREDIT CARD xx4589 at Swiggy on 12-Oct-26 via UPI. Avl Lmt: Rs.45,000.00. - HDFC Bank");
    assert_eq!(rp.amount_paise, 120000);
    assert_eq!(rp.merchant, "Swiggy");
    assert_eq!(rp.account_mask.as_deref(), Some("4589"));
    assert_eq!(rp.payment_method.as_deref(), Some("RUPAY_CC"));
}