-- Throwaway local database. No financial plaintext or private keys belong here.
CREATE TABLE accounts (owner TEXT PRIMARY KEY, root_device TEXT NOT NULL);
CREATE TABLE devices (
  owner TEXT NOT NULL, id TEXT NOT NULL, public_jwk TEXT NOT NULL,
  wrapped_key TEXT NOT NULL, revoked INTEGER NOT NULL DEFAULT 0,
  PRIMARY KEY (owner, id)
);
CREATE TABLE requests (
  owner TEXT NOT NULL, device TEXT NOT NULL, nonce TEXT NOT NULL,
  PRIMARY KEY (owner, device, nonce)
);
CREATE TABLE changes (
  sequence INTEGER PRIMARY KEY AUTOINCREMENT,
  owner TEXT NOT NULL, operation_id TEXT NOT NULL,
  digest TEXT NOT NULL, envelope TEXT NOT NULL,
  UNIQUE (owner, operation_id)
);
