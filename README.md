# BreakBoot

**Delete your `@PreAuthorize`. Would your tests notice?**

![CI](https://github.com/SeannyBoyyy/breakboot/actions/workflows/ci.yml/badge.svg)
![Java](https://img.shields.io/badge/Java-17%2B-orange)
![License](https://img.shields.io/badge/License-MIT-blue)

Tests can all pass while nothing checks your security. BreakBoot removes each security, validation and transaction rule from your Spring Boot app, one at a time, and runs your tests. If they still pass, that rule is **NOT TESTED**.

On [Spring PetClinic REST](https://github.com/spring-petclinic/spring-petclinic-rest), a well-known sample app, you can delete any one of its 37 security rules and every test still passes (commit `04e7c08`, December 2026). Its tests run with security turned on, but none expects a 403. Writing a missing test also confirmed a bug: a user with the wrong role got 500 instead of 403 ([pull request](https://github.com/spring-petclinic/spring-petclinic-rest/pull/419)).

    Found 6 rules. First, your tests as they are...
    ...

      NOT TESTED  @PreAuthorize        ShopController.java:19
      NOT TESTED  @Min                 OrderRequest.java:6
      caught      .hasRole()           SecurityConfig.java:23
      caught      .authenticated()     SecurityConfig.java:24
      caught      @NotBlank            OrderRequest.java:6
      caught      @Valid               ShopController.java:25

    Your tests miss 2 of 6.
      Security      1 of 3 not tested
      Validation    1 of 3 not tested

## Try it

You need Java 17+. The first run downloads what it needs.

    git clone https://github.com/SeannyBoyyy/breakboot
    cd breakboot
    java BreakBoot.java scan examples/admin-api

## Scan your own app

It is one file, with nothing to add to your build.

    curl -O https://raw.githubusercontent.com/SeannyBoyyy/breakboot/main/BreakBoot.java
    java BreakBoot.java scan path/to/your-app

It works on a copy, so your code is never edited. Each rule costs one test run, so a large app takes a while.

## In GitHub Actions

The build fails when a rule has no test.

```yaml
- uses: actions/checkout@v5
- uses: actions/setup-java@v5
  with:
    distribution: temurin
    java-version: 17
- uses: SeannyBoyyy/breakboot@v1
  with:
    path: .
```

## What it removes

| Kind | Rules |
|---|---|
| Security | `@PreAuthorize`, `@PostAuthorize`, `@Secured`, `@RolesAllowed`, and URL rules such as `hasRole` and `authenticated` (swapped for `permitAll`) |
| Validation | `@Valid`, `@Validated`, `@NotBlank`, `@Min`, `@Size` and the other Jakarta constraints |
| Transactions | `@Transactional`, unless it is read-only |

Limits:

- It covers one Maven or Gradle module at a time. For a multi-module Maven project, run `mvn install -DskipTests` first.
- `access(...)` rules are not checked.
- It runs `mvn test`, or `mvn verify` if your `pom.xml` names the failsafe plugin, so `*IT` tests count. With Gradle, only `gradle test` counts.
- Rules are removed one at a time. If two guard the same thing (a URL rule and `@PreAuthorize`), both can show NOT TESTED even when a test checks it.

**NOT TESTED** means no test noticed. It does not mean your app is open to attack.

[PIT](https://pitest.org) changes the code inside methods, not these rules. [Arcmutate](https://www.arcmutate.com) adds annotation checks to PIT and is commercial, with free licences for open source. BreakBoot is free for any code and needs no setup, but does only this job.

## Practice mode: fix a planted bug

![A round of BreakBoot](docs/demo.gif)

BreakBoot can also plant one hidden bug in a copy of a project and time how fast you fix it.

    java BreakBoot.java daily

Fix the bug in `demo-broken`, then stop the clock:

    java BreakBoot.java check demo-broken

A bug is kept only if your tests catch it, and bug types take turns.

## Commands

Run each as `java BreakBoot.java <command> <folder>`. `daily` and `stats` need no folder.

| Command | What it does |
|---|---|
| `scan` | Lists the rules your tests do not protect |
| `daily` | Plants today's bug, the same for everyone. Only your first finish counts |
| `start` | Plants a bug in a copy of the project, going through all of them before any repeats |
| `check` | Shows failing tests; stops the clock when all pass, with your tests and build file unchanged |
| `hint` | Shows which file is broken. Your share line says you used it |
| `giveup` | Shows the fix |
| `stats` | Shows solved count, best time and daily streak |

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
