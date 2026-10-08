/// Splits `total_paisa` across `count` people so the parts sum EXACTLY to total.
/// Port of `lib/core/bill_splitter.dart` `splitBillPaisa`.
/// `div_euclid`/`rem_euclid` match Dart `~/`/`%` on non-negative totals;
/// on negatives Rust keeps the exact sum where Dart drifts (improvement,
/// real inputs are non-negative). Counts past 10k return empty (FFI OOM guard).
pub fn split_bill_paisa(total_paisa: i64, count: usize) -> Vec<i64> {
    // Audit: unclamped count is an OOM vector via FFI (`split_bill(u64::MAX)`).
    // 10k people is absurd for a bill; refuse beyond it.
    if count == 0 || count > 10_000 {
        return vec![];
    }
    if count == 1 {
        return vec![total_paisa];
    }
    let n = count as i64;
    let base = total_paisa.div_euclid(n);
    let rem = total_paisa.rem_euclid(n);
    (0..n).map(|i| base + i64::from(i < rem)).collect()
}

/// A simplified debt transfer from debtor to creditor.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct DebtSettlement {
    pub debtor: String,
    pub creditor: String,
    pub amount_paise: i64,
}

/// Simplifies bilateral debts into at most N - 1 net transfers using greedy min-cash-flow.
/// Takes a slice of `(participant_name, net_balance_paise)` where positive is owed money
/// (creditor) and negative owes money (debtor).
///
/// Returns empty if total net balances don't sum to 0 (conservation of money) or if count is 0.
pub fn simplify_debts(balances: &[(String, i64)]) -> Vec<DebtSettlement> {
    if balances.is_empty() {
        return Vec::new();
    }

    // Safety guard: net balances must sum to 0 (within standard split tolerances)
    let sum: i64 = balances.iter().map(|(_, b)| *b).sum();
    if sum != 0 {
        return Vec::new();
    }

    // Separate into debtors (amount < 0) and creditors (amount > 0)
    // Debtor stores positive amount owed for ease of calculation
    let mut debtors: Vec<(String, i64)> = balances
        .iter()
        .filter(|(_, b)| *b < 0)
        .map(|(name, b)| (name.clone(), -b))
        .collect();

    let mut creditors: Vec<(String, i64)> = balances
        .iter()
        .filter(|(_, b)| *b > 0)
        .map(|(name, b)| (name.clone(), *b))
        .collect();

    let mut settlements = Vec::new();

    while !debtors.is_empty() && !creditors.is_empty() {
        // Sort descending by amount to minimize total transactions greedily
        debtors.sort_by(|a, b| b.1.cmp(&a.1));
        creditors.sort_by(|a, b| b.1.cmp(&a.1));

        let (debtor_name, debt) = debtors.remove(0);
        let (creditor_name, credit) = creditors.remove(0);

        let settle_amount = debt.min(credit);
        settlements.push(DebtSettlement {
            debtor: debtor_name.clone(),
            creditor: creditor_name.clone(),
            amount_paise: settle_amount,
        });

        if debt > settle_amount {
            debtors.push((debtor_name, debt - settle_amount));
        } else if credit > settle_amount {
            creditors.push((creditor_name, credit - settle_amount));
        }
    }

    settlements
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn splits_evenly() {
        assert_eq!(split_bill_paisa(3000, 3), vec![1000, 1000, 1000]);
    }

    #[test]
    fn remainder_spread_to_first_people() {
        assert_eq!(split_bill_paisa(100, 3), vec![34, 33, 33]);
        assert_eq!(split_bill_paisa(1, 2), vec![1, 0]);
    }

    #[test]
    fn parts_always_sum_exactly() {
        for (total, count) in [(12345, 7), (999, 2), (5000, 1), (1, 20)] {
            let parts = split_bill_paisa(total, count);
            assert_eq!(parts.iter().sum::<i64>(), total);
        }
    }

    #[test]
    fn simplify_debts_three_people_cycle() {
        // Alice owes Bob 1000, Bob owes Charlie 1000 -> Alice owes Charlie 1000
        // Net: Alice -1000, Bob 0, Charlie +1000
        let balances = vec![
            ("Alice".to_string(), -1000),
            ("Bob".to_string(), 0),
            ("Charlie".to_string(), 1000),
        ];
        let settlements = simplify_debts(&balances);
        assert_eq!(settlements.len(), 1);
        assert_eq!(settlements[0], DebtSettlement {
            debtor: "Alice".to_string(),
            creditor: "Charlie".to_string(),
            amount_paise: 1000,
        });
    }

    #[test]
    fn simplify_debts_four_people_complex() {
        // Alice: -3000, Bob: -2000, Charlie: +4000, David: +1000
        // Total sum = 0
        let balances = vec![
            ("Alice".to_string(), -3000),
            ("Bob".to_string(), -2000),
            ("Charlie".to_string(), 4000),
            ("David".to_string(), 1000),
        ];
        let settlements = simplify_debts(&balances);
        // Greedily: Alice (-3000) and Charlie (+4000) -> Alice pays Charlie 3000. Charlie left +1000.
        // Bob (-2000) pays Charlie 1000 (Charlie done) and David 1000 (David done).
        // Total settlements should be <= N - 1 = 3
        assert!(settlements.len() <= 3);

        // Verify net reconciliation
        let mut net_reconciled: std::collections::HashMap<String, i64> = std::collections::HashMap::new();
        for s in &settlements {
            *net_reconciled.entry(s.debtor.clone()).or_insert(0) -= s.amount_paise;
            *net_reconciled.entry(s.creditor.clone()).or_insert(0) += s.amount_paise;
        }

        assert_eq!(net_reconciled.get("Alice"), Some(&-3000));
        assert_eq!(net_reconciled.get("Bob"), Some(&-2000));
        assert_eq!(net_reconciled.get("Charlie"), Some(&4000));
        assert_eq!(net_reconciled.get("David"), Some(&1000));
    }

    #[test]
    fn simplify_debts_invalid_non_zero_sum() {
        let balances = vec![
            ("Alice".to_string(), -1000),
            ("Bob".to_string(), 500),
        ];
        assert!(simplify_debts(&balances).is_empty());
    }
}
