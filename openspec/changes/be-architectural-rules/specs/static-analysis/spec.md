# Spec Delta

## REMOVED Requirements

### Requirement: Domain packages are checked for framework imports
**Reason**: The Spring and `jakarta.persistence` blocklist is replaced by a stricter allowlist that also covers `:app` and every other library.
**Migration**: See `architecture-rules`, "Domain packages import only an allowlist" and "The checks cover the application modules". `./gradlew konsist` keeps running the domain check.
