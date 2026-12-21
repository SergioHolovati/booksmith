-- Estorno e contestação do Pix (21/12/2026): a compra de créditos estornada volta os créditos que ainda estão na
-- conta (kind 'refund', crédito negativo) e fica marcada como 'refunded'.
alter table billing.wallet_entries drop constraint wallet_entries_kind_check;
alter table billing.wallet_entries add constraint wallet_entries_kind_check
    check (kind in ('topup', 'grant', 'hold', 'refund'));
alter table billing.wallet_topups drop constraint wallet_topups_status_check;
alter table billing.wallet_topups add constraint wallet_topups_status_check
    check (status in ('pending', 'paid', 'expired', 'failed', 'refunded'));
