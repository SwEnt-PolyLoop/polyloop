<!-- Made with Claude. -->
# Issue tracker: GitHub

Issues and specs for this repo live as GitHub issues. Use the `gh` CLI for all operations.

## Conventions

- **Create an issue**: `gh issue create --title "..." --body "..."`. Use a heredoc for multi-line bodies.
- **Read an issue**: `gh issue view <number> --json number,title,body,labels,comments`.
- **List issues**: `gh issue list --state open --json number,title,body,labels,comments --jq '[.[] | {number, title, body, labels: [.labels[].name], comments: [.comments[].body]}]'` with appropriate `--label` and `--state` filters.
- **Make an issue a sub-issue of a parent**: `gh issue create --parent <parent> ...`, or `gh issue edit <parent> --add-sub-issue <child>` afterwards (`gh` 2.94+). Older `gh`: `gh api --method POST repos/<owner>/<repo>/issues/<parent>/sub_issues -F sub_issue_id=<child-db-id>` (the child's database id, `gh api repos/<owner>/<repo>/issues/<child> --jq .id`, not its `#number`). Without sub-issues, put `Part of #<parent>` at the top of the child body.
- **Comment on an issue**: `gh issue comment <number> --body "..."`
- **Apply / remove labels**: `gh issue edit <number> --add-label "..."` / `--remove-label "..."`
- **Close**: `gh issue close <number> --comment "..."`

Infer the repo from `git remote -v`; `gh` does this automatically when run inside a clone.

## The board

Every issue is tracked on the [PolyLoop Scrum Board](https://github.com/orgs/SwEnt-PolyLoop/projects/1) (org project 1). `gh project` commands need the `project` scope: `gh auth refresh -s project`.

- **Epic → user story → task.** An epic (`Epic: <Name>`) holds user stories; a user story (`US-NN <title>`: "As a …, I want …, so that …", with Given / When / Then acceptance criteria) holds the tasks that build it, as sub-issues.
- **A task** has a title ending with its estimate, `(N hours)`, and a body with Context, Goal, Acceptance criteria (checkboxes, the last one "Follows the Definition of Done (AGENTS.md)") and Out of scope when needed.
- **Fields.** `Status` moves Product Backlog → Upcoming issues → Sprint Backlog → In Development → In Review → Done in S<n>. `Sprint` is the sprint number, `Estimated Time` the hours of the title, `Actual Time` the hours really spent. `Priority` (High, Medium or Low), `Task Type` (Frontend, Backend, Fix, Tests, Docs…) and `Epic` are free text.
- **When you close a task, fill its `Actual Time`.** When the last task of a user story closes, check the story's acceptance criteria and close it, or leave a comment saying what is missing and keep it open.

Set a field with `gh project item-edit 1 --owner SwEnt-PolyLoop --url <issue URL> --field "Actual Time" --number <hours>` (`--text` for a text field, `--value "<option>"` for `Status`), one field per call (checked with `gh` 2.102; older versions need the ids from `gh project field-list 1 --owner SwEnt-PolyLoop` and `--project-id`, `--id`, `--field-id`).

GitHub shares one number space across issues and PRs, so a bare `#42` may be either: resolve with `gh pr view 42` and fall back to `gh issue view 42`.
