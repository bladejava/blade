## Summary

- What changed and why?

## Verification

- [ ] `./mvnw -B -ntp verify` (or targeted modules + `ArchitectureTest`, `PublicApiTest`, `DocsTest`)
- [ ] `python3 e2e/drift.py` (`No drift`)
- [ ] `cd template/web && npm run check && npm run build` (if frontend/client changed)
