/** Typed destinations for the forum's native navigation stack. */
package vn.tuivoz.app.navigation

sealed interface TuiVozRoute {
    data object Forums : TuiVozRoute
    data class New(val page: Int = 1) : TuiVozRoute
    data object Search : TuiVozRoute
    data object Inbox : TuiVozRoute
    data class Forum(val id: Long, val page: Int = 1) : TuiVozRoute
    data object Conversations : TuiVozRoute
    data class Conversation(val id: Long) : TuiVozRoute
    data class ProfilePost(val id: Long) : TuiVozRoute
    data class Personal(val kind: String) : TuiVozRoute
    data class Thread(val id: Long, val page: Int = 1, val postId: Long? = null) : TuiVozRoute
    data class Profile(val id: Long) : TuiVozRoute
    data class Compose(val kind: String, val destination: String? = null, val text: String = "") : TuiVozRoute
}
