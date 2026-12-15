# EDGAR formats as built

What the EDGAR code reads today (SB-402…SB-410, BT-028), written from the merged code and tests. All parsers are
pure and read saved text; only `EdgarClient` touches the network, and nothing in the live path calls it. Errors
are not data (D-001): every parser throws `SourceFailureException` on malformed input, and an empty result means
"nothing filed". Test fixtures (`adapters/src/test/resources/edgar/`) are synthetic.

## Which file gives what

| File | Class | Gives |
|---|---|---|
| Daily index `form.yyyyMMdd.idx` | `FormIndexParser` | every filing of one day: form type, company, CIK, date filed, file name; `forms("4", "4/A")` keeps Form 4 rows |
| `company_tickers.json` | `TickerCikMapper` | ticker → 10-digit zero-padded CIK |
| Company submissions `CIK##########.json` | `SubmissionsMapper` | one company's Form 4 / 4/A filings in a filing-date range |
| Filing `index.json` | `EdgarClient` | the filing's one `.xml` document (the ownership XML) |
| Form 4 XML (`ownershipDocument`) | `Form4Parser` | `InsiderTransaction`s, one per non-derivative transaction |
| — | `EdgarPaths` | URLs: a filing document, a daily index (no HTTP, no User-Agent) |

## Fields the parsers read

- **`form.idx`** (`FormIndexParser`): preamble lines, a header with `Form Type`, `Company Name`, `CIK`,
  `Date Filed`, `File Name`, a dashed rule, then fixed-width rows. Column boundaries come from the header
  positions, not fixed offsets. Dates `yyyyMMdd` (daily) or `yyyy-MM-dd` (quarterly). A bad CIK, date, empty field
  or short row throws with the line number.
- **`company_tickers.json`** (`TickerCikMapper`): per entry `ticker` and `cik_str` (number or digit string, 1–10
  digits, not 0). Case-insensitive ticker; one ticker with two CIKs throws; unknown ticker → empty.
- **submissions** (`SubmissionsMapper`): only `filings.recent`, the parallel arrays `accessionNumber`, `form`,
  `filingDate`, `reportDate`, `primaryDocument`. Keeps form exactly `4` or `4/A` with `filingDate` in `[from, to]`,
  file order. Arrays of different lengths throw; a blank `reportDate` is `null`.
- **Form 4 XML** (`Form4Parser`): `documentType` (`4`, or `4/A` → `amendment`; anything else throws),
  `issuer/issuerCik`, `issuer/issuerTradingSymbol`, `reportingOwner/reportingOwnerId/rptOwnerCik` and `rptOwnerName`,
  `reportingOwnerRelationship` (`isDirector`, `isOfficer`, `isTenPercentOwner`, `isOther` as `1`/`0`/`true`/`false`;
  absent = no; `officerTitle` optional). Per `nonDerivativeTable/nonDerivativeTransaction`: `transactionDate/value`
  (a trailing time-zone offset is cut), `transactionCoding/transactionCode`, `transactionAmounts/transactionShares`,
  `transactionPricePerShare` (optional: absent or footnote-only → null), `transactionAcquiredDisposedCode` (`A`/`D`),
  `postTransactionAmounts/sharesOwnedFollowingTransaction`, `ownershipNature/directOrIndirectOwnership` (`D`/`I`).
  Several reporting owners → each transaction once, under the first owner, roles of all owners merged (SB-403).
  A DOCTYPE is refused, so external entities and entity expansion fail (SB-404).
- **Downstream** (`application/insider`): `InsiderBuys` keeps only `transactionCode` `P` with `A`, positive price
  and shares, and applies 4/A amendments first; `BuyCluster` groups buys by transaction date.

## Reporting delay

A Form 4 is due two business days after the trade, so the filing date is later than `transactionDate`. R4 counts
a purchase as known on its **filing date** (D-010 §7). `InsiderTransaction` carries no filing date: it comes from
the daily index (`Date Filed`) or submissions (`filingDate`), and the caller passes only filings already known.

## Not handled yet

- No adapter implements the `InsiderFilings` port; nothing wires EDGAR into the live path or the Claude prompt.
- `derivativeTable` (options, warrants, exercises) and `nonDerivativeHolding` rows are ignored.
- `filings.files` (older submissions pages) is ignored: only what `recent` still lists is returned.
- A filing whose `index.json` lists no `.xml` or several is skipped by `EdgarClient`, not guessed.
- No holiday calendar: `EdgarClient` asks every calendar day; a 404 daily index means "no filings that day".
- Footnotes are not read (a footnote-only price is null).

## Live fetching and the User-Agent

SEC asks for a contact User-Agent and at most 10 requests a second. `EdgarClient` (backtest download, BT-028) takes
the User-Agent only from `SIGNALBOT_EDGAR_USER_AGENT`, has no default and refuses to start without it, and spaces
requests at least 100 ms apart. No name or address is in the code or the repository. Running it, and any live
fetcher, needs **Aika's decision on the User-Agent contact** (`docs/backlog/QUESTIONS-BEFORE-LEAVE.md`, "After the
vacation"); agents and tests never call sec.gov.
