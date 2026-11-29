-- Estante: o autor fica sabendo dos comentários novos. comments_seen_at = quando o autor abriu os comentários da
-- obra pela última vez (o que veio depois aparece como novo); last_comment_notified_at = último e-mail de
-- "comentários novos" (no máximo um por obra a cada 12 horas). comment_emails: o autor pode desligar o e-mail.
alter table shelf.works add column comments_seen_at timestamptz;
alter table shelf.works add column last_comment_notified_at timestamptz;

alter table shelf.preferences add column comment_emails boolean not null default true;
