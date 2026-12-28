--liquibase formatted sql

--changeset ronin:1-accounts
CREATE TABLE players (
  id         text PRIMARY KEY,
  alias      text NOT NULL,
  kind       text NOT NULL CHECK (kind IN ('guest', 'passkey')),
  created_at timestamptz NOT NULL
);

CREATE TABLE guest_devices (
  token_hash text PRIMARY KEY,
  player_id  text NOT NULL REFERENCES players (id)
);

CREATE TABLE sessions (
  token_hash text PRIMARY KEY,
  player_id  text NOT NULL REFERENCES players (id),
  expires_at timestamptz NOT NULL
);
CREATE INDEX sessions_player ON sessions (player_id);

--changeset ronin:2-duels
CREATE TABLE duels (
  id              text PRIMARY KEY,
  status          text NOT NULL CHECK (status IN ('open', 'active', 'finished', 'forfeited', 'cancelled')),
  host            text NOT NULL REFERENCES players (id),
  guest           text REFERENCES players (id),
  ruleset_version int NOT NULL,
  log             bytea,
  result          text,
  started_at      timestamptz,
  finished_at     timestamptz
);
CREATE INDEX duels_host ON duels (host);
CREATE INDEX duels_guest ON duels (guest);
CREATE INDEX duels_status ON duels (status);

CREATE TABLE invites (
  code       text PRIMARY KEY,
  host       text NOT NULL REFERENCES players (id),
  expires_at timestamptz NOT NULL,
  duel_id    text NOT NULL REFERENCES duels (id)
);

--changeset ronin:3-passkeys
CREATE TABLE credentials (
  credential_id text PRIMARY KEY,
  player_id     text NOT NULL REFERENCES players (id),
  public_key    bytea NOT NULL,
  sign_count    bigint NOT NULL,
  created_at    timestamptz NOT NULL
);
CREATE INDEX credentials_player ON credentials (player_id);

CREATE TABLE recovery_codes (
  player_id text NOT NULL REFERENCES players (id),
  code_hash text NOT NULL,
  used_at   timestamptz,
  PRIMARY KEY (player_id, code_hash)
);
