UPDATE incidents i SET resolved_at = now() WHERE resolved_at IS NULL AND EXISTS (
  SELECT 1 FROM incidents n WHERE n.monitor_id = i.monitor_id AND n.resolved_at IS NULL
    AND (n.started_at, n.id) > (i.started_at, i.id));
CREATE UNIQUE INDEX ux_incidents_open ON incidents (monitor_id) WHERE resolved_at IS NULL;
ALTER TABLE incidents ADD COLUMN webhook_sent BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE incidents ADD COLUMN email_sent BOOLEAN NOT NULL DEFAULT FALSE;
CREATE TABLE email_confirmations (
  user_id UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
  email VARCHAR(255) NOT NULL,
  token_hash VARCHAR(64) NOT NULL,
  sent_at TIMESTAMP WITH TIME ZONE NOT NULL,
  confirmed_at TIMESTAMP WITH TIME ZONE,
  PRIMARY KEY (user_id, email));
-- endereços já em uso continuam recebendo alertas
INSERT INTO email_confirmations
  SELECT DISTINCT user_id, lower(notify_email), '', now(), now() FROM monitors WHERE notify_email IS NOT NULL;
