"""NativeGuide reliability scorecard: real captured screens, fixed accepted answers, live planner.

Separate from the coverage-gated suite in backend/tests. Run from backend/:

    uv run python -m scorecard --adapter legacy --runs 4 --label baseline-run1
    uv run pytest scorecard/tests -q

Nothing here imports `nativeguide` at module level: the planner tree under test (the frozen
baseline or the live tree) is imported only inside a fresh worker process, with its own source
folder first on sys.path, so two trees never mix in one interpreter.
"""
