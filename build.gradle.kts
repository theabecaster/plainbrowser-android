buildscript {
    dependencyLocking.lockMode = LockMode.STRICT
    configurations.classpath { resolutionStrategy.activateDependencyLocking() }
}

plugins {
    id("plain.root")
}
