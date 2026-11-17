package com.stockbook.app

/** More monkey seeds, in their own JVM (see testOptions.forkEvery). */
class MonkeyTest2 : MonkeyTestBase() {
    @org.junit.Test fun monkeySeed4() = run(4, 500)

    @org.junit.Test fun monkeySeed5() = run(5, 500)

    @org.junit.Test fun monkeySeed6() = run(6, 500)
}
