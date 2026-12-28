package com.trasbd.qardiobridge.ui.model

import com.trasbd.qardiobridge.scale.WeighIn

/** Everything the scale card shows, and what its buttons do. */
data class ScaleUiModel(
    val server: String?, // null until it has been entered
    val latest: WeighIn?,
    val status: String,
    val isFetching: Boolean,
    val onFetch: () -> Unit,
    // The second value is the new token, or null to keep the saved one
    val onChangeServer: (String, String?) -> Unit
)
