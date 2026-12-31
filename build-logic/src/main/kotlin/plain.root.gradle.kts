val sourceRules = tasks.register<SourceRules>("sourceRules") {
    root = layout.projectDirectory
    plugins = layout.projectDirectory.file("gradle/plugins.txt")
    isolation = layout.projectDirectory.file("gradle/isolation.tsv")
    // Read after every build file: a module counts when one of our plugins gave it licenseCheck.
    fun folders(ours: Boolean) = provider {
        subprojects.filter { ("licenseCheck" in it.tasks.names) == ours }.map { it.projectDir.relativeTo(rootDir).invariantSeparatorsPath }
    }
    modules = folders(true)
    strangers = folders(false)
    sources.from(
        layout.projectDirectory.asFileTree.matching {
            include("**/*.kt", "**/*.java", "**/*.gradle.kts", "**/build.gradle", "local.properties", "**/gradle.lockfile", "**/src/*/res/**/*.xml", "**/src/*/AndroidManifest.xml")
            // .claude holds other worktrees, spikes/ throwaway builds of their own (docs/plan/06, 7.3).
            exclude("build-logic/src/test/**", "**/build/**", "**/.gradle/**", ".claude/**", ".ios-ref/**", "spikes/**")
        },
    )
}

val checkModules = tasks.register<ModulesCheck>("checkModules") {
    group = "verification"
    description = "Holds gradle/modules.tsv against the modules of this build."
    modules = layout.projectDirectory.file("gradle/modules.tsv")
    // Gradle makes a project of every folder on the way (:engine). Such a one has no build file and no sources.
    built = provider { subprojects.filter { it.buildFile.exists() || it.file("src").exists() || it.childProjects.isEmpty() }.map { it.path } }
    checked = provider { subprojects.filter { "checkLayers" in it.tasks.names }.map { it.path } }
}

// What scripts/check.sh reads to know which modules a change reaches.
fun TaskContainer.graph(name: String, says: String, compares: Boolean) = register<ModuleGraph>(name) {
    group = "verification"
    description = says
    compare = compares
    file = layout.projectDirectory.file("gradle/module-graph.json")
    modules = provider {
        val kinds = LayerRules(layout.projectDirectory.file("gradle/modules.tsv").asFile.readText(), "").rows
        subprojects.filter { it.path in kinds }.map { module ->
            val uses = module.configurations.flatMap { it.dependencies.withType<ProjectDependency>() }.map { it.path }
            listOf(module.path, module.projectDir.relativeTo(rootDir).invariantSeparatorsPath, kinds.getValue(module.path).kind, uses.joinToString(",")).joinToString("\t")
        }
    }
}
tasks.graph("moduleGraph", "Writes gradle/module-graph.json.", compares = false)
val checkModuleGraph = tasks.graph("checkModuleGraph", "Holds gradle/module-graph.json against this build.", compares = true)

tasks.register("plainLint") {
    group = "verification"
    description = "The lints of the whole repo (scripts/check.sh --lint). Each module adds its own."
    dependsOn(sourceRules, checkModules, checkModuleGraph)
}
