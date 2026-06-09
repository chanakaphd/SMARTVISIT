package com.example

/**
 * ADMIN CONFIGURATION
 * 
 * Change the values below to customize the Field Visit Log application.
 * This is designed for IT officers or administrators to change configuration easily.
 */
object Config {
    // 1. UPDATE ADMIN EMAIL HERE
    // Change this to the email address where all submitted field logs should be sent.
    const val ADMIN_EMAIL = "admin@example.com"

    // 2. UPDATE VISIT TYPES DROPDOWN OPTIONS HERE
    // You can add, remove, or rename the options in this list. 
    // They will automatically populate the dropdown spinner in the user interface.
    val VISIT_TYPES = listOf(
        "Client Visit",
        "Recovery Visit",
        "Other" // Users can add options here or change them
    )
}
