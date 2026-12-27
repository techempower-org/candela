# Contributing

- This repo is public. Opt your clone into its push hook once: `git config core.hooksPath .githooks`. Every push then runs the personal-data shape pass (`pd-prepush` from the maintainers' config tree) over what is being pushed, and a host without that pass refuses the push. The hook has no scanning logic of its own. Its test is `scripts/test-pre-push-hook.sh` (run by hand; it needs the installed pass), its mutants `scripts/perturb-pre-push-hook.sh`.
