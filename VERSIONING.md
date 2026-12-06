# Versioning Strategy

Linux Logs Reader follows Semantic Versioning (`MAJOR.MINOR.PATCH`):

- **Minor Version Bumps (`1.x.0`)**: Every time a new feature, engine integration, or workbench tool is added.
- **Patch Version Bumps (`1.x.y`)**: Bug fixes, performance optimizations, and UI refinements.
- **Major Version Bumps (`x.0.0`)**: Breaking architectural changes or major platform redesigns.

## Release Checklist

1. Update `<version>` in `pom.xml`.
2. Document changes in `CHANGELOG.md`.
3. Run `mvn test` and `.\scripts\package-windows.ps1 -Version <version>`.
4. Commit changes and create an annotated tag:
   ```bash
   git tag -a v<version> -m "Release v<version>"
   git push origin main --tags
   ```
5. GitHub Actions (`.github/workflows/release.yml`) automatically builds the Windows portable ZIP and Inno Setup `.exe` installer and attaches them to the GitHub Release.
