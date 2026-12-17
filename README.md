# Ghadd: Gaze Guard

A free, open-source phone filter that helps you guard your gaze: it blocks unwanted sites and apps, forces safe search, and hides people on screen by the gender you choose.

Status: version 1.0.0 is built and in review on a real phone. It is not released yet. Start with [docs/HANDOVER.md](docs/HANDOVER.md) and [AGENTS.md](AGENTS.md).

## Develop

Install the prerequisites from section 6 of [docs/HANDOVER.md](docs/HANDOVER.md).

- `make test` runs the unit tests.
- `make lint` runs ktlint, Android lint and the Go and Python checks.
- `make build` builds the `play` and `apk` debug apps.
- `make lists` compiles the blocklists into `dist/blocklists`.
- `make ml-venv` creates `ml/.venv` with the light Python tools. `make test` and `make lint` use it.

License: AGPL-3.0.
