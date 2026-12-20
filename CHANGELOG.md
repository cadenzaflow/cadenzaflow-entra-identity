# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/).

## [Unreleased]

### Added
- Initial Entra ID (Azure AD) identity provider plugin for CadenzaFlow, backed by
  Microsoft Graph, mirroring the scope of the cadenzaflow-keycloak plugin: user and
  group resolution, transitive memberships, enumeration with `@odata.nextLink`
  paging, displayName group-id mapping with a uniqueness guard, HTTP 429 throttling
  retries honoring `Retry-After`, and a Caffeine-backed query cache.
- SSO-only by design: `checkPassword` always returns false (Entra ROPC is a legacy
  grant and intentionally unsupported).
- `ENTRA-01031` warning when a query result is truncated at `max-result-size`.
- Architecture tests (ArchUnit) and an on-demand PIT mutation-testing profile.
- Complete setup and testing guide (`docs/setup-and-testing-guide.md`), verified
  against a live Entra tenant.

### Changed
- Built and tested against CadenzaFlow 1.3.1 (before: 1.2.1), with the Spring
  Framework versions of that platform release: 6.2.19 for the primary artifact
  and 7.0.11 for the `-4` artifact.
