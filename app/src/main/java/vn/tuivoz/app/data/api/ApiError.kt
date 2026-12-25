/** Structured API failures retaining server permission details. */
package vn.tuivoz.app.data.api

data class ApiError(val status: Int, val code: String?, override val message: String, val missingScope: String? = null, val uncertain: Boolean = false) : Exception(message) {
    val permissionDenied get() = status == 401 || status == 403
    val definitivelyRejected get() = !uncertain && status in 400..499 && status != 408
}
