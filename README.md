# BreakBoot

**A new Spring Boot bug every day. Find it, fix it, share your time.**

![CI](https://github.com/SeannyBoyyy/breakboot/actions/workflows/ci.yml/badge.svg)
![Java](https://img.shields.io/badge/Java-17%2B-orange)
![License](https://img.shields.io/badge/License-MIT-blue)

![A round of BreakBoot](docs/demo.gif)

BreakBoot copies your project, plants one hidden bug and starts a timer.
A bug is kept only if your tests catch it, and bug types take turns.

## Quick start

You need Java 17+. The first run downloads what it needs.

    git clone https://github.com/SeannyBoyyy/breakboot
    cd breakboot
    java BreakBoot.java daily

Fix the bug in `demo-broken`, then stop the clock:

    java BreakBoot.java check demo-broken

## Commands

Run each as `java BreakBoot.java <command> <folder>`. `daily` and `stats` need no folder.

| Command | What it does |
|---|---|
| `daily` | Plants today's bug, the same for everyone. Only your first finish counts |
| `start` | Plants a bug in a copy of the project |
| `check` | Shows failing tests; stops the clock when all pass, with your tests and build file unchanged |
| `hint` | Shows which file is broken. Your share line says you used it |
| `giveup` | Shows the fix |
| `stats` | Shows solved count, best time and daily streak |

## Play on your own project

    java BreakBoot.java start path/to/your-app

It works with Maven and Gradle projects whose tests pass. Your original is never edited. A test run that hangs is stopped.

## Bugs it can plant

- Missing `@Service`, `@Repository`, `@RestController`, `@Entity` or `@Transactional`
- Missing `@PathVariable` or `@RequestBody`
- Singular URL typo
- Flipped `==`, off by one, `&&` to `||`
- `.equals` to `==`, `*` to `+`, `min` to `max`, `limit` to `skip`
- Wrong `true`/`false`
- Skipped first result

The demo app can get 15 of the 17 bug types. It is a small shop API with products, users and orders. The rest need code that uses them.

## Add a bug type

It is one line in `BreakBoot.java`:

    new Rule("name shown to player", "regex to find", "replacement")

Pull requests are welcome.

## License

MIT
