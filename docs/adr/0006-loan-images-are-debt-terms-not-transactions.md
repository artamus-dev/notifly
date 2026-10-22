# Loan images are debt terms, not transactions

A shared loan statement (SLoan, GLoan) describes an obligation, not money moving, so it never enters transaction parsing: it opens the debt editor pre-filled for review and nothing is saved until the owner chooses Save. Values the image does not print, or prints ambiguously (original principal, first installment date, malformed amounts), stay blank for the owner to enter rather than being inferred from paid counts, totals minus fees, or current due dates. This keeps detected debts consistent with ADR 0004's rule that debts become records only after explicit confirmation.

Installments the image marks Paid (or an aggregate Amount Paid when no rows are shown) become separate `NEEDS_REVIEW` expense drafts with no account and no debt link. We rejected auto-linking them to the new debt or folding them into Already paid: the owner may have already recorded those payments, and the statement's paid total may or may not include them, so either automatic choice risks counting the same money twice. The owner links each confirmed payment, or adds it to Already paid, once.

## Consequences

- Installment debts may store an exact total that differs from payment × count, so the final payment absorbs the lender's rounding. Schedule, coverage and next-due logic treat the last installment as `total − each × (count − 1)`; existing debts whose total equals payment × count are unaffected.
- Loan detection runs before receipt parsing and before the share-source decision. Like all shared images, it is not allow-list gated (see `docs/agents/security.md`).
- Detected loans get a second OCR pass with the bundled model, sparse segmentation and upscaling, even when Accurate text recognition is on, because the accurate model misread peso signs on the reference layouts. Details and verification live in `docs/LOAN_IMAGE_IMPORT.md`.
