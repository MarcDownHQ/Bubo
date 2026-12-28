# DEC-20261228-ef2041 Match the native coverage runtime to the compiler

**Kind** Rule

**Status** active

**Who** The implementing agent chose the runtime selection for the project owner's whole-project coverage requirement.

**When** 2026-12-28

**What** Ask the GCC that compiled the instrumented C objects for its libgcov archive. Give that archive a private name when linking the coverage bridge. Require nonempty profile data for every notes file.

**Why** The linker can select another installed GCC version's runtime. Its rejected profiles leave gcov free to report every line as unexecuted.

**Where** `test/coverage/collect.sh`

**Tests** `test/bridge.cjs` exercises the instrumented library. The collector checks every profile before reading line counts.

**Evidence** GitHub Actions job 161783825916 on 815dce7 mixed GCC 13.3 objects with the 14.2 runtime. Ubuntu 24.04 with both installed reproduced the failure. The corrected run produced all three profiles. Removing or emptying a profile failed collection.

**Revisit** Recheck the archive selection if the coverage build changes compilers or linkers.
