# Repository layout

The published repository contains project source, tests, open licensing notices, user-facing documentation, and build/verification tooling needed to independently build and use public distributions.

Maintainer operating state is local-only and not part of the repository. Private specifications (`spec/`) and maintainer operations (`.internal/`) are excluded from version control and all distributions. Public source must remain independently buildable without either private directory. Public CI/build verification will be added once implementation and real build artifacts exist.
