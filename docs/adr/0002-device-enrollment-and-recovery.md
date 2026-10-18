# Device enrollment and recovery

New devices join through QR approval from an approved device, with a recovery code as the fallback when no approved device survives. Show recovery codes during sync setup; email password reset alone must not unlock financial content. This preserves device-only decryption at the cost of losing access if the owner loses every approved device and their recovery material.

Sync setup requires confirming selected parts of the recovery code to demonstrate it was saved, with a clear explanation of the loss-of-access consequence. An approved device can list and revoke other devices. Revocation must block further sync and protect future changes; it cannot erase information already downloaded by a lost device.

After recovery, or when the owner suspects the recovery code was copied, issue a replacement and invalidate the old code. Require the owner to save and verify the replacement. This must not be described as taking back previously downloaded data; cryptographic handling of copied older recovery material remains protocol-design work.

Google sign-in identifies the sync account but does not itself approve a device or grant decryption access. Recovery-code format, secure storage, key-rotation mechanics, and revocation protocol remain unresolved. No encryption protocol or cryptographic library has been selected.
