CREATE TABLE users (
  uid text PRIMARY KEY CHECK (uid ~ '^[a-zA-Z0-9_-]{1,128}$'),
  role text NOT NULL CHECK (role IN ('parent','child')),
  created_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE pairing_requests (
  code_hash text PRIMARY KEY,
  parent_id text NOT NULL UNIQUE REFERENCES users(uid) ON DELETE CASCADE,
  expires_at timestamptz NOT NULL
);

CREATE TABLE devices (
  device_id text PRIMARY KEY REFERENCES users(uid) ON DELETE CASCADE,
  name text NOT NULL CHECK (char_length(name) BETWEEN 1 AND 64),
  fid text CHECK (fid ~ '^[A-Za-z0-9_-]{22}$'),
  last_seen timestamptz NOT NULL DEFAULT now(),
  sharing boolean NOT NULL DEFAULT false,
  status text NOT NULL DEFAULT 'idle',
  next_request_at timestamptz
);

CREATE TABLE device_links (
  link_id text PRIMARY KEY,
  device_id text NOT NULL UNIQUE REFERENCES devices(device_id) ON DELETE CASCADE,
  parent_id text NOT NULL REFERENCES users(uid) ON DELETE CASCADE,
  linked_at timestamptz NOT NULL DEFAULT clock_timestamp(),
  grant_expires_at timestamptz,
  CHECK (parent_id <> device_id)
);
CREATE INDEX device_links_parent ON device_links(parent_id);

-- Each link gets an independent history. Deleting the link removes all its data.
CREATE TABLE location_history (
  link_id text NOT NULL REFERENCES device_links(link_id) ON DELETE CASCADE,
  captured_at timestamptz NOT NULL,
  latitude double precision NOT NULL CHECK (latitude BETWEEN -90 AND 90),
  longitude double precision NOT NULL CHECK (longitude BETWEEN -180 AND 180),
  accuracy double precision NOT NULL CHECK (accuracy > 0 AND accuracy <= 5000),
  PRIMARY KEY (link_id, captured_at)
);
CREATE INDEX history_expiry ON location_history(captured_at);
-- This view avoids duplicating sensitive coordinates or allowing the latest point to diverge.
CREATE VIEW locations AS
  SELECT DISTINCT ON(link_id) * FROM location_history
  WHERE captured_at > now() - interval '7 days' ORDER BY link_id, captured_at DESC;

CREATE TABLE screen_sessions (
  session_id text PRIMARY KEY,
  link_id text NOT NULL REFERENCES device_links(link_id) ON DELETE CASCADE,
  quality integer NOT NULL CHECK (quality IN (360,480,720,1080)),
  status text NOT NULL CHECK (status IN ('requested','active','ended')),
  created_at timestamptz NOT NULL DEFAULT now(),
  expires_at timestamptz NOT NULL,
  accepted_at timestamptz,
  ended_at timestamptz,
  reason text
);
CREATE UNIQUE INDEX one_open_session ON screen_sessions(link_id) WHERE status <> 'ended';
CREATE INDEX session_expiry ON screen_sessions(expires_at) WHERE status <> 'ended';
CREATE INDEX session_cleanup ON screen_sessions(ended_at) WHERE status = 'ended';

CREATE TABLE signaling (
  seq bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  session_id text NOT NULL REFERENCES screen_sessions(session_id) ON DELETE CASCADE,
  message_id text NOT NULL CHECK (message_id ~ '^[cp](0|[1-9][0-9]?|[1-4][0-9]{2})$'),
  sender_id text NOT NULL,
  type text NOT NULL CHECK (type IN ('candidate','offer','answer')),
  data text NOT NULL CHECK (char_length(data) BETWEEN 1 AND 65536),
  created_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (session_id, message_id)
);
CREATE INDEX signal_delivery ON signaling(session_id,seq);

CREATE TABLE audit_logs (
  id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  actor_id text NOT NULL,
  device_id text NOT NULL,
  action text NOT NULL,
  session_id text,
  created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX audit_retention ON audit_logs(created_at);
CREATE INDEX audit_device ON audit_logs(device_id, created_at DESC);
