# Security policy

This is an independent demo project, not affiliated with any airline. It is not production software.

## Supported version

Only the latest commit on `main` is supported. There are no releases or backports.

## Reporting a vulnerability

Please report it privately with GitHub's "Report a vulnerability" button on the repository's Security tab (private vulnerability reporting). Do not open a public issue for a vulnerability.

This is a best-effort project: a reply may take some days.

## Scope

- This is a demo with fictional data. Do not run it on the public internet as it is.
- Some limits are known and by design, and are described in the "Known limits" section of the [README](README.md). Read it first. Please do not report these as new vulnerabilities:
  - there is no user login;
  - a booking is protected only by two facts (a contact email and a reference or last name), not by an account;
  - the services share static API keys instead of using a full identity system.
- A weakness that is not in that list, or a way around a protection that the README says exists (for example the nginx rate limit, the confirmation step or the `X-API-Key` check), is welcome as a report.

## Secrets

Never commit an OpenAI key or any other secret. Keep real values in `.env`, which git ignores, and keep `.env.example` free of real values. If you find a secret in the history, report it privately.
