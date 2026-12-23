CREATE TABLE alert_channels (
  id UUID PRIMARY KEY,
  user_id UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
  name VARCHAR(80) NOT NULL,
  type VARCHAR(10) NOT NULL CHECK (type IN ('EMAIL', 'WEBHOOK')),
  target VARCHAR(500) NOT NULL
);
CREATE TABLE monitor_channels (
  monitor_id UUID NOT NULL REFERENCES monitors (id) ON DELETE CASCADE,
  channel_id UUID NOT NULL REFERENCES alert_channels (id) ON DELETE CASCADE,
  PRIMARY KEY (monitor_id, channel_id)
);
CREATE TABLE channel_deliveries (
  incident_id UUID NOT NULL REFERENCES incidents (id) ON DELETE CASCADE,
  channel_id UUID NOT NULL REFERENCES alert_channels (id) ON DELETE CASCADE,
  kind VARCHAR(10) NOT NULL,
  attempts INTEGER NOT NULL DEFAULT 0,
  next_attempt_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
  created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
  sent_at TIMESTAMP WITH TIME ZONE,
  PRIMARY KEY (incident_id, channel_id, kind)
);
