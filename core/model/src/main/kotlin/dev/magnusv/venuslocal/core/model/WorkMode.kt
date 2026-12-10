package dev.magnusv.venuslocal.core.model

enum class WorkMode {
    /** Follows the house: stores surplus, covers demand. Needs a smart meter. */
    SelfConsumption,

    /** Runs the user's own charge/discharge rules. */
    Manual,

    /** Keeps the battery full for outages and charges whenever the grid is available. */
    Ups,

    /** Price-driven optimisation. Only available where the device computes it locally. */
    AiOptimization,

    /** Externally commanded power for a limited time (home automation). */
    Passive,
}
