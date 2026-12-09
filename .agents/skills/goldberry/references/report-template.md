# Report template

The report is read by someone who was away while the work happened. Order it by what they need to know first. Link every file you mention so they can open it. Use real numbers.

```markdown
One or two sentences: what ran, on what, and the headline (N bugs fixed, M left for you, nothing pushed).

## Device status
- Every setting restored, each with its value read back after restoring.
- Which install was used, and that the user's own install was not touched.
- Anything left behind on purpose (test build installed, a simulator, a local server).

## Commits
Local only unless told otherwise. One line each: hash, what it contains.

## Harness added
The files, one line each on what they do. How it is kept out of normal test runs.

## Bugs fixed
Per platform, numbered. For each:
- **What the user would have seen**, in plain words, with the screen and the conditions (text size, data, device).
- The cause in one sentence, with a link to the file and line.
- The fix in one sentence.
- The regression test that now guards it.

## Verification
- Unit tests: passed count out of total.
- Regression tests: passed count, on which devices.
- Post-fix explorer run: seeds, total steps, environments, violations by severity.
- Post-fix sweep: pages covered, violations.
- Existing UI suites: which, and results.
- Anything that failed or was skipped, and why.

## Left for your decision
Numbered. For each: what was found, the evidence (numbers, screenshot), why it was not fixed (design call, off-limits file, product behaviour), and a recommendation.

## Run it again
The exact commands, per platform, with the opt-in switch, seeds and step count.
```

Guidance:

- Describe each bug by its effect first. "Tapping the home tab from a pushed screen did nothing" is the finding; the navigation stack detail is the cause.
- Keep the decision section short and specific. Each item should be answerable in a word.
- If a property was loosened to remove a false positive, list that too. It is a change to the specification and the user should know what is no longer being checked.
- State what the run did not cover: screens the walk never reached, flows on the deny list, platforms or sizes not tested.
