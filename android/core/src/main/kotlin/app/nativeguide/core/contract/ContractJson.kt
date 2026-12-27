package app.nativeguide.core.contract

import kotlinx.serialization.json.Json

/** The one JSON configuration for talking to the backend. */
val ContractJson: Json = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    // has_focused_password is sent even when false.
    encodeDefaults = true
}
