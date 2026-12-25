/** Contract checks for API v1 query/JSON serialization, envelopes, and write uncertainty. */
package vn.tuivoz.app.data.api

import org.junit.Assert.*
import org.junit.Test
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import vn.tuivoz.app.ui.screens.recentDestination

class ApiContractTest {
    @Test fun replyWritesOnceAndReturnsUnwrappedLocation() {
        MockWebServer().use { server ->
            server.start()
            val repository = TuiVozRepository(server.url("/").toString())
            server.enqueue(ok("""{"post":{"post_id":40},"pagination":{"last_page":2}}"""))
            val response = repository.createPost(9, "Nội dung")
            assertEquals(vn.tuivoz.app.ui.screens.ReplyLocation(40, 2),
                vn.tuivoz.app.ui.screens.replyLocation(9, response))
            server.takeRequest().apply {
                assertEquals("POST", method)
                assertEquals("/api/v1/posts", path)
                assertJson(this, """{"thread_id":9,"message":"Nội dung"}""")
            }
            server.enqueue(ok("{}"))
            repository.createPost(9, "Ảnh", "key")
            assertJson(server.takeRequest(), """{"thread_id":9,"message":"Ảnh","attachment_key":"key"}""")
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
            assertThrows(Exception::class.java) { repository.createPost(9, "Không lặp") }
            assertEquals(3, server.requestCount)
        }
    }
    private fun ok(data: String) = MockResponse().setBody("""{"ok":true,"data":$data}""")
    private fun failure(status: Int, code: String, message: String = "Request failed", details: String? = null): MockResponse {
        val extra = if (details == null) "" else ""","details":$details"""
        return MockResponse().setResponseCode(status).setBody(
            """{"ok":false,"error":{"code":"$code","message":"$message","status":$status$extra}}"""
        )
    }
    private fun assertJson(request: RecordedRequest, expected: String) {
        assertEquals(Json.parseToJsonElement(expected), Json.parseToJsonElement(request.body.readUtf8()))
    }

    @Test fun parsedPagesKeepPrefixIdWithItsLabelAcrossStickyLinkedAndDetailRows() {
        val raw = """{"data":{"sticky":[{"thread_id":1,"title":"Ghim","prefix":"thảo luận","prefix_id":"12"}],
            "threads":[{"thread_id":1,"title":"Duplicate","prefix":"tin tức","prefix_id":13},
            {"Thread":{"thread_id":2,"title":"Hỏi","prefix":"thắc mắc","prefix_id":16}},
            {"thread_id":3,"title":"Review","prefix":"đánh giá","prefix_id":14},
            {"thread_id":4,"title":"Invalid","prefix":"thảo luận","prefix_id":"bad"},
            {"thread_id":5,"title":"Blank","prefix":" ","prefix_id":12}],
            "pagination":{"last_page":3,"total":21}}}"""
        val root = ApiPayloadReader.root(raw)
        val threads = ApiPayloadReader.threads(root)
        assertEquals(threads, ApiPayloadReader.threads(raw))
        assertEquals(listOf(12L, 16L, 14L, null, null), threads.map { it.prefixId })
        assertEquals(listOf("thảo luận", "thắc mắc", "đánh giá", "thảo luận", null), threads.map { it.prefix })
        assertEquals(true, threads.first().sticky)
        assertEquals(3, ApiPayloadReader.lastPage(root))
        assertEquals(21, ApiPayloadReader.paginationTotal(root))

        val linked = ApiPayloadReader.linkedRows(
            """{"results":[{"prefix_id":14,"result":{"prefix":"wrong","Thread":{"title":"Hỏi","prefix":"thắc mắc","prefix_id":16}}},
            {"prefix_id":12,"result":{"title":"Khác","prefix":"đánh giá"}}]}""", "results", "result"
        )
        assertEquals("Hỏi", ApiPayloadReader.text(linked.first(), "title"))
        assertEquals("thắc mắc", ApiPayloadReader.prefixLabel(linked.first()))
        assertEquals(16L, ApiPayloadReader.prefixId(linked.first()))
        assertNull(ApiPayloadReader.prefixId(linked.last()))
        val detail = ApiPayloadReader.detail(ApiPayloadReader.root(
            """{"results":{"Thread":{"title":"Review","prefix":"đánh giá","prefix_id":14}}}"""
        ), "thread")!!
        assertEquals(14L, ApiPayloadReader.prefixId(detail))
    }

    @Test fun pagePostsDistinguishMissingCapabilitiesFromExplicitDenials() {
        val raw = """{"data":{"posts":[{"Post":{"post_id":8,"User":{"user_id":19},
            "message":" [b]exact[/b] ","can_react":false,"can_bookmark":true,
            "is_bookmarked":false,"visitor_reaction_id":0,"can_edit":"false"}}]}}"""
        val post = ApiPayloadReader.posts(ApiPayloadReader.root(raw)).single()
        assertEquals(post, ApiPayloadReader.posts(raw).single())
        assertEquals(19L, post.actions.author)
        assertEquals(" [b]exact[/b] ", post.actions.originalMessage)
        assertEquals(false, post.actions.canReact)
        assertEquals(false, post.actions.canEdit)
        assertEquals(true, post.actions.canBookmark)
        assertEquals(false, post.actions.bookmarked)
        assertNull(post.actions.canReport)
        assertTrue(post.actions.reactionKnown)
        assertNull(post.actions.reaction)
    }

    @Test fun reactionCountsAndForumTitleAreReadTolerantly() {
        val posts = ApiPayloadReader.posts("""{"posts":[
            {"post_id":1,"message":"a","reaction_counts":{"1":5,"2":"3","3":0,"4":-1,"5":"bad","x":2,"6":1.5}},
            {"post_id":2,"message":"b","reaction_counts":null},
            {"post_id":3,"message":"c","reaction_counts":"bad"}]}""")
        assertEquals(mapOf(1L to 5, 2L to 3, 3L to 0), posts[0].actions.reactionCounts)
        assertTrue(posts[1].actions.reactionCounts.isEmpty())
        assertTrue(posts[2].actions.reactionCounts.isEmpty())
        assertEquals("Điểm báo", ApiPayloadReader.forumTitle(ApiPayloadReader.root(
            """{"thread":{"Forum":{"title":"Điểm báo"}}}""")["thread"] as JsonObject))
        assertEquals("Thảo luận", ApiPayloadReader.forumTitle(ApiPayloadReader.root(
            """{"thread":{"forum":{"title":"Thảo luận"}}}""")["thread"] as JsonObject))
        assertNull(ApiPayloadReader.forumTitle(JsonObject(emptyMap())))
    }

    @Test fun pinsAndUnknownMetadata() {
        val raw = """{"sticky":[{"thread_id":2}],"threads":[{"thread_id":1,"is_unread":true,"discussion_open":false,"Forum":{"title":"Tin"}},{"thread_id":2}]}"""
        val rows = ApiPayloadReader.threads(raw)
        assertEquals(listOf(2L, 1L), rows.map { it.id })
        assertEquals(true, rows.first().sticky)
        assertNull(rows.first().open)
        assertEquals("Tin", rows.last().forum)
        assertEquals(true, rows.last().unread)
        assertEquals(false, rows.last().open)
        assertEquals(listOf(1L, 2L), ApiPayloadReader.threads(raw, false).map { it.id })
        assertNull(ApiPayloadReader.posts("""{"posts":[{"post_id":9,"position":-1}]}""").single().position)
    }

    @Test fun requiredPrefixMustBeUsable() {
        val raw = """{"forum":{"type_data":{"require_prefix":true,"prefixes":[{"prefix_id":4,"title":"Tin"},{"prefix_id":5,"title":"Ẩn","is_usable":false}]}}}"""
        val rules = ApiPayloadReader.postingRules(raw)
        assertTrue(rules.accepts(4))
        assertFalse(rules.accepts(5))
        assertFalse(rules.accepts(null))
        assertTrue(ApiPayloadReader.postingRules(raw.replace("true", "false")).accepts(null))
        assertTrue(ApiPayloadReader.postingRules(raw.replace("Tin", " ")).webOnly)
    }

    @Test fun unreadLookupFindsFirstLaterPostEvenOnPageBoundary() {
        var requests = 0
        fun fetch(page: Int): List<kotlinx.serialization.json.JsonObject> {
            requests++
            val rows = (1..20).joinToString { offset ->
                val id = (page - 1) * 20 + offset
                """{"post_id":$id,"post_date":${10000 + id}}"""
            }
            return ApiPayloadReader.rows("""{"posts":[$rows]}""", "posts")
        }
        assertNull(firstUnread(500, 0, ::fetch))
        assertEquals(0, requests)
        assertEquals(ReadingPoint(301, 6001), firstUnread(500, 16000, ::fetch))
        assertTrue(requests <= 9)
        assertEquals(ReadingPoint(301, 6013), firstUnread(500, 16012, ::fetch))
        assertNull(firstUnread(500, 20000, ::fetch))
    }

    @Test fun watchUsesServerStateAndHonorsExplicitDenial() {
        assertTrue(mayWatch(ApiPayloadReader.root("""{"is_watching":false}""")))
        assertFalse(mayWatch(ApiPayloadReader.root("""{"can_watch":false}""")))
        MockWebServer().use { server ->
            server.start()
            val repo = TuiVozRepository(server.url("/").toString())
            for (watch in listOf(true, false)) {
                server.enqueue(ok("{}"))
                repo.watchThread(42, watch)
                val request = server.takeRequest()
                assertEquals("POST", request.method)
                assertEquals("/api/v1/threads/42/watch", request.path)
                assertJson(request, """{"watch":$watch}""")
            }
        }
    }

    @Test fun forumAndThreadCreationPreserveOptionalPrefixAndAttachmentFields() {
        MockWebServer().use { server ->
            server.start()
            val repo = TuiVozRepository(server.url("/").toString())
            repeat(5) { server.enqueue(ok("{}")) }
            repo.forum(12)
            repo.createThread(12, "both", "body", prefixId = 4, attachmentKey = "key")
            repo.createThread(12, "prefix", "body", prefixId = 4)
            repo.createThread(12, "attachment", "body", attachmentKey = "key")
            repo.createThread(12, "plain", "body")
            assertEquals("/api/v1/forums/12", server.takeRequest().path)
            server.takeRequest().apply {
                assertEquals("POST", method)
                assertEquals("/api/v1/threads", path)
                assertJson(this, """{"node_id":12,"title":"both","message":"body","prefix_id":4,"attachment_key":"key"}""")
            }
            assertJson(server.takeRequest(), """{"node_id":12,"title":"prefix","message":"body","prefix_id":4}""")
            assertJson(server.takeRequest(), """{"node_id":12,"title":"attachment","message":"body","attachment_key":"key"}""")
            assertJson(server.takeRequest(), """{"node_id":12,"title":"plain","message":"body"}""")
        }
    }

    @Test fun editStagesAgainstPostAndIncludesOnlyTheNewKey() {
        MockWebServer().use { server ->
            server.start()
            val repo = TuiVozRepository(server.url("/").toString())
            repeat(3) { server.enqueue(ok("{}")) }
            repo.composerAttachmentKey("editPost", 42)
            repo.editPost(42, "edit", "key42")
            repo.editPost(42, "plain")
            val key = server.takeRequest()
            assertEquals("POST", key.method)
            assertEquals("/api/v1/attachments/key", key.path)
            assertJson(key, """{"context":{"post_id":42}}""")
            val edit = server.takeRequest()
            assertEquals("POST", edit.method)
            assertEquals("/api/v1/posts/42", edit.path)
            assertJson(edit, """{"message":"edit","attachment_key":"key42"}""")
            assertJson(server.takeRequest(), """{"message":"plain"}""")
        }
    }

    @Test fun pickerExcludesInactiveAndUnmarkedReactions() {
        val raw = """{"reactions":[{"reaction_id":1,"title":"Ưng","active":true},
            {"reaction_id":2,"title":"Gạch","active":true},{"reaction_id":3,"title":"Haha","active":false},
            {"reaction_id":4,"title":"Wow"}]}"""
        assertEquals(listOf("Ưng", "Gạch"), ApiPayloadReader.reactions(raw).map { it.title })
    }

    @Test fun authorsUseNestedAvatarWithSafeSizeFallback() {
        val raw = """{"posts":[{"post_id":1,"User":{"avatar_urls":{"m":null,"s":"https://data.voz.vn/s.png"}}},
            {"post_id":2,"User":{"avatar_urls":{"m":"javascript:bad","s":null}}}]}"""
        val rows = ApiPayloadReader.posts(raw)
        assertEquals("https://data.voz.vn/s.png", rows.first().filterFields["avatar_url"])
        assertNull(rows.last().filterFields["avatar_url"])
    }

    @Test fun inboxIdentityUsesOneActorAndNeverShowsTheViewerAsThePeer() {
        fun participants(raw: String, conversation: Boolean = true) =
            ApiPayloadReader.inboxParticipants(ApiPayloadReader.root(raw), conversation)

        val alert = participants("""{"user_id":8,"username":"Wrong","read_date":null,
            "User":{"user_id":9,"username":"Lan","avatar_urls":{"m":"http://bad.example/a","s":"https://safe.example/a"}}}""", false)
        assertEquals(InboxIdentity("Lan", "https://safe.example/a"), alert.identity(null))
        assertEquals(true, alert.unread)
        assertEquals(false, participants("""{"read_date":2}""", false).unread)
        assertEquals(true, participants("""{"read_date":0,"view_date":8}""", false).unread)
        assertEquals(true, participants("""{"read_date":null,"view_date":8}""", false).unread)
        assertEquals(false, participants("""{"read_date":2,"view_date":0,"is_unread":true}""", false).unread)
        assertNull(participants("""{"is_unread":false,"view_date":8}""", false).unread)
        assertNull(participants("""{"read_date":-1}""", false).unread)
        assertNull(participants("""{"read_date":"invalid"}""", false).unread)
        assertNull(participants("""{"username":null}""", false).identity(null).name)

        val group = participants("""{"user_id":5,"is_unread":true,
            "Starter":{"user_id":5,"username":"Minh","avatar_urls":{"m":"https://safe.example/minh"}},
            "recipients":{"5003":"Mai","5":"Minh","1002":"Linh","0":"bad"}}""")
        assertEquals(InboxIdentity(), group.identity(null))
        assertEquals(InboxIdentity("Minh", "https://safe.example/minh", 1), group.identity(5003))
        assertEquals(InboxIdentity("Linh", "https://data.voz.vn/avatars/s/1/1002.jpg", 1), group.identity(5))
        assertEquals(true, group.unread)
        assertEquals(false, participants("""{"is_unread":0}""").unread)
        assertEquals(InboxIdentity(), participants("""{"recipients":{"5":"Minh"}}""").identity(7))
        for (avatars in listOf("null", """{"s":null}""", """{"m":"https://user@bad.example/a"}""", "[]")) {
            assertNull(participants("""{"Starter":{"user_id":5,"username":"Minh","avatar_urls":$avatars}}""").identity(7).avatar)
        }
        assertEquals("https://data.voz.vn/avatars/s/0/5.jpg",
            participants("""{"Starter":{"user_id":5,"username":"Minh"}}""").identity(7).avatar)
    }

    @Test fun searchCreatesAnIdThenReadsNestedPostsAndSubsequentPages() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val repo = TuiVozRepository(server.url("/").toString())
            server.enqueue(ok("""{"search":{"search_id":72}}"""))
            server.enqueue(ok("""{"results":[{"result":{"post_id":99,"thread_id":92,"message":"[b]hello[/b]",
                "Thread":{"title":"topic"},"User":{"user_id":8,"username":"Test","avatar_urls":{"s":"https://data.voz.vn/avatar.jpg"}}}}],
                "pagination":{"last_page":2}}"""))
            server.enqueue(ok("""{"results":[]}"""))
            val id = repo.createSearch("  hello  ", false)
            val first = repo.api.read("/api/v1/search/$id", mapOf("page" to 1))
            val row = ApiPayloadReader.linkedRows(first, "results", "result").single()
            assertEquals(99L, ApiPayloadReader.id(row, "post_id"))
            assertEquals("topic", ApiPayloadReader.text(row, "title"))
            assertEquals("[b]hello[/b]", ApiPayloadReader.text(row, "message"))
            assertEquals("Test", ApiPayloadReader.filterFields(row)["username"])
            assertEquals("https://data.voz.vn/avatar.jpg", ApiPayloadReader.avatar(row))
            repo.api.read("/api/v1/search/$id", mapOf("page" to ApiPayloadReader.lastPage(first)))
            val create = server.takeRequest()
            assertEquals("POST", create.method)
            assertEquals("/api/v1/search", create.path)
            assertJson(create, """{"keywords":"hello","search_type":"post","order":"date"}""")
            assertEquals("/api/v1/search/72?page=1", server.takeRequest().path)
            assertEquals("/api/v1/search/72?page=2", server.takeRequest().path)
            assertEquals(3, server.requestCount)
        }
    }

    @Test fun memberSearchResolvesOnlyExactNamesAndRetainsProfilePermissionErrors() {
        MockWebServer().use { server ->
            server.start()
            val repo = TuiVozRepository(server.url("/").toString())
            server.enqueue(ok("""{"users":[{"user_id":1,"username":"tester"},{"user_id":8,"username":"Test"}]}"""))
            server.enqueue(ok("""{"search":{"search_id":23}}"""))
            server.enqueue(ok("""{"results":[]}"""))
            server.enqueue(ok("""{"users":[{"user_id":1,"username":"tester"}]}"""))
            server.enqueue(ok("""{"search":{"search_id":24}}"""))
            server.enqueue(ok("""{"profile_posts":[{"profile_post_id":3}],"pagination":{"last_page":4}}"""))
            server.enqueue(failure(403, "member_limits_viewing_profile", "Member limits viewing profile."))
            assertEquals(23L, repo.createSearch("test", true))
            assertEquals("/api/v1/users/find?username=test", server.takeRequest().path)
            val member = server.takeRequest()
            assertEquals("POST", member.method)
            assertEquals("/api/v1/search/member", member.path)
            assertJson(member, """{"user_id":8,"content":"post"}""")
            repo.searchResults(23, 2)
            assertEquals("/api/v1/search/23?page=2", server.takeRequest().path)
            val partial = assertThrows(IllegalArgumentException::class.java) { repo.createSearch(" tes ", true) }
            assertEquals("Không tìm thấy thành viên.", partial.message)
            assertEquals("/api/v1/users/find?username=tes", server.takeRequest().path)
            assertEquals(24L, repo.createSearch(" 8 ", true))
            val numeric = server.takeRequest()
            assertEquals("/api/v1/search/member", numeric.path)
            assertJson(numeric, """{"user_id":8,"content":"post"}""")
            val page = repo.profilePosts(8, 2)
            assertEquals(4, ApiPayloadReader.lastPage(page))
            assertEquals(3L, ApiPayloadReader.id(ApiPayloadReader.rows(page, "profile_posts").single(), "profile_post_id"))
            assertEquals("/api/v1/users/8/profile-posts?page=2", server.takeRequest().path)
            val error = assertThrows(ApiError::class.java) { repo.profilePosts(8, 3) }
            assertTrue(error.permissionDenied)
            assertEquals("member_limits_viewing_profile", error.code)
        }
    }

    @Test fun memberSearchContentVariantsOmitNullAndReuseSearchIdPaging() {
        MockWebServer().use { server ->
            server.start()
            val repo = TuiVozRepository(server.url("/").toString())
            repeat(4) { server.enqueue(ok("""{"search":{"search_id":31}}""")) }
            server.enqueue(ok("""{"results":[{"type":"profile_post","result":{"profile_post_id":7,"user_id":8,"username":"Minh","message":"[b]wall[/b]"}}],"pagination":{"last_page":2}}"""))
            server.enqueue(ok("""{"results":[{"type":"thread","result":{"thread_id":12,"title":"Chủ đề","username":"Minh","message":"Mở đầu"}}],"pagination":{"last_page":2}}"""))
            repo.searchMember(8, null)
            val all = server.takeRequest()
            assertEquals("/api/v1/search/member", all.path)
            assertJson(all, """{"user_id":8}""")
            repo.searchMember(8, "thread")
            assertJson(server.takeRequest(), """{"user_id":8,"content":"thread"}""")
            repo.searchMember(8)
            assertJson(server.takeRequest(), """{"user_id":8,"content":"post"}""")
            val created = repo.searchMember(8, "post")
            assertEquals(31L, ApiPayloadReader.id(ApiPayloadReader.root(created)["search"] as kotlinx.serialization.json.JsonObject, "search_id"))
            assertJson(server.takeRequest(), """{"user_id":8,"content":"post"}""")
            val page1 = repo.searchResults(31, 1)
            val row = ApiPayloadReader.linkedRows(page1, "results", "result").single()
            assertEquals(7L, ApiPayloadReader.id(row, "profile_post_id"))
            assertEquals("Minh", ApiPayloadReader.filterFields(row)["username"])
            repo.searchResults(31, 2)
            assertEquals("/api/v1/search/31?page=1", server.takeRequest().path)
            assertEquals("/api/v1/search/31?page=2", server.takeRequest().path)
            assertEquals(6, server.requestCount)
        }
    }

    @Test fun nodeChildrenKeepOrderVisibilityAndLastAuthorMetadata() {
        val raw = """{"nodes":[
            {"node_id":1,"parent_node_id":0,"node_type_id":"Category","title":"Nhóm"},
            {"node_id":2,"parent_node_id":1,"node_type_id":"Forum","title":"Cha"},
            {"node_id":3,"parent_node_id":2,"node_type_id":"Forum","title":"Con A","display_in_list":false},
            {"node_id":4,"parent_node_id":2,"node_type_id":"Forum","title":"Con B","display_in_list":true},
            {"node_id":5,"parent_node_id":2,"node_type_id":"SearchForum","title":"Con C","type_data":{"display_in_list":false}},
            {"node_id":6,"parent_node_id":2,"node_type_id":"Category","title":"Con loại"},
            {"node_id":7,"parent_node_id":2,"node_type_id":"Forum","title":"Con D","type_data":{"display_in_list":"invalid"}}
        ]}"""
        val nodes = ApiPayloadReader.nodeTree(raw)
        assertEquals(listOf(1L, 2L, 3L, 4L, 5L, 6L, 7L), nodes.map { it.id })
        assertEquals(listOf(0, 1, 2, 2, 2, 2, 2), nodes.map { it.depth })
        val children = nodes.filter { it.parent == 2L && it.depth == 2 }
        assertEquals(listOf(3L, 4L, 5L, 6L, 7L), children.map { it.id })
        assertEquals(listOf(false, true, false, true, true), children.map { it.displayInList })
        assertEquals(listOf("Category", "Forum", "Forum", "Forum", "SearchForum", "Category", "Forum"), nodes.map { it.type })

        val mapped = ApiPayloadReader.nodeTree("""{"nodes":[
            {"node_id":10,"node_type_id":"Forum","title":"Đầu"},
            {"node_id":11,"node_type_id":"Forum","title":"Sau"},
            {"node_id":12,"node_type_id":"Forum","title":"Con đầu của 10"}],
            "tree_map":{"0":[11,10],"10":[12]}}""")
        assertEquals(listOf(11L, 10L, 12L), mapped.map { it.id })
        assertEquals(listOf(null, null, 10L), mapped.map { it.parent })

        val threads = ApiPayloadReader.threads("""{"threads":[
            {"thread_id":8,"title":"Có tác giả","username":"A","last_post_username":"B","last_post_user_id":42},
            {"thread_id":9,"title":"Thiếu ID","last_post_user_id":"bad"},
            {"Thread":{"thread_id":10,"title":"Nested","last_post_date":123,"last_post_username":"C","last_post_user_id":"17"}}]}""")
        assertEquals(listOf(42L, null, 17L), threads.map { it.lastAuthorId })
        assertEquals(123L, threads.last().lastDate)
        assertEquals("C", threads.last().lastAuthor)
        assertNull(threads[1].lastAuthor)
    }

    @Test fun inboxUsesNestedBookmarkPostsAndServerReadDate() {
        MockWebServer().use { server ->
            server.start()
            val repo = TuiVozRepository(server.url("/").toString())
            server.enqueue(ok("""{"bookmarks":[{"bookmark_id":3,"Post":{"post_id":41,"Thread":{"title":"topic"}}}]}"""))
            server.enqueue(ok("""{"threads":[{"thread_id":10}]}"""))
            server.enqueue(ok("""{"alerts":[{"alert_id":4}],"pagination":{"total":12}}"""))
            repeat(2) { server.enqueue(ok("{}")) }
            val post = ApiPayloadReader.linkedRows(repo.bookmarks(2), "bookmarks", "Post").single()
            assertEquals(41L, ApiPayloadReader.id(post, "post_id"))
            assertEquals(10L, ApiPayloadReader.threads(repo.watched()).single().id)
            assertEquals(12, ApiPayloadReader.paginationTotal(repo.unreadAlerts()))
            repo.markAlertRead(4)
            repo.markConversationRead(7, 123456)
            assertEquals("/api/v1/bookmarks?page=2", server.takeRequest().path)
            assertEquals("/api/v1/watched?page=1", server.takeRequest().path)
            assertEquals("/api/v1/alerts?unread=1", server.takeRequest().path)
            val alert = server.takeRequest()
            assertEquals("POST", alert.method)
            assertEquals("/api/v1/alerts/4/mark", alert.path)
            assertJson(alert, """{"read":true}""")
            val message = server.takeRequest()
            assertEquals("POST", message.method)
            assertEquals("/api/v1/conversations/7/mark-read", message.path)
            assertJson(message, """{"date":123456}""")
        }
    }

    @Test fun conversationCreationReplyEditAndLeaveUseDistinctIdentifiers() {
        MockWebServer().use { server ->
            server.start()
            val repo = TuiVozRepository(server.url("/").toString())
            repeat(4) { server.enqueue(ok("{}")) }
            repo.createConversation(listOf(8, 9), "title", "body")
            repo.replyConversation(21, "reply")
            repo.editConversationMessage(43, "edited")
            repo.leaveConversation(21)
            val create = server.takeRequest()
            assertEquals("POST", create.method)
            assertEquals("/api/v1/conversations", create.path)
            assertJson(create, """{"recipient_ids":[8,9],"title":"title","message":"body"}""")
            val reply = server.takeRequest()
            assertEquals("POST", reply.method)
            assertEquals("/api/v1/conversation-messages", reply.path)
            assertJson(reply, """{"conversation_id":21,"message":"reply"}""")
            val edit = server.takeRequest()
            assertEquals("POST", edit.method)
            assertEquals("/api/v1/conversation-messages/43", edit.path)
            assertJson(edit, """{"message":"edited"}""")
            val leave = server.takeRequest()
            assertEquals("DELETE", leave.method)
            assertEquals("/api/v1/conversations/21", leave.path)
            assertEquals(0L, leave.bodySize)
        }
    }

    @Test fun interruptedReplyRecoveryReadsNewestPageWithoutReposting() {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(ok("""{"pagination":{"last_page":3},"posts":[]}"""))
            server.enqueue(ok("""{"posts":[{"username":"A","message":"old"},{"username":"B","message":"latest"}]}"""))
            val repo = TuiVozRepository(server.url("/").toString())
            assertEquals(listOf("B · latest", "A · old"), repo.recentDestination("reply", "123"))
            for (page in listOf(1, 3)) {
                val request = server.takeRequest(2, TimeUnit.SECONDS)!!
                assertEquals("GET", request.method)
                assertEquals("/api/v1/threads/123/posts?page=$page", request.path)
            }
            assertEquals(2, server.requestCount)
        }
    }

    @Test fun profilePrivacyIsNotABanAndUnknownFailuresAreRetried() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val repo = TuiVozRepository(server.url("/").toString())
            for (code in listOf("member_limits_viewing_profile", "unexpected", "this_users_profile_is_not_available")) {
                server.enqueue(failure(403, code))
            }
            assertFalse(repo.isBanned(1))
            assertTrue(runCatching { repo.isBanned(2) }.exceptionOrNull() is ApiError)
            assertTrue(repo.isBanned(2))
            assertFalse(repo.isBanned(1))
            assertTrue(repo.isBanned(2))
            assertEquals(3, server.requestCount)
        }
    }

    @Test fun interruptedUnreadReadCanRefreshImmediatelyWithoutReplay() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val api = TuiVozApi(server.url("/").toString(), fixture = true)
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            server.enqueue(ok("""{"pagination":{"total":3}}"""))
            suspend fun read() = api.read("/api/v1/alerts", mapOf("unread" to true))
            val request = async(Dispatchers.IO) { read() }
            val path = "/api/v1/alerts?unread=1"
            assertEquals(path, server.takeRequest(5, TimeUnit.SECONDS)?.path)
            kotlinx.coroutines.withTimeout(3000) { request.cancelAndJoin() }
            assertTrue(request.isCancelled)
            val resumed = kotlinx.coroutines.withTimeout(3000) { read() }
            assertEquals(3, ApiPayloadReader.paginationTotal(resumed))
            assertEquals(path, server.takeRequest(5, TimeUnit.SECONDS)?.path)
            assertEquals(2, server.requestCount)
        }
    }

    @Test fun threadReadAndModeratorWarningUseV1Contracts() {
        MockWebServer().use { server ->
            server.start()
            val repo = TuiVozRepository(server.url("/").toString())
            repeat(3) { server.enqueue(ok("{}")) }
            repo.markThreadRead(42, 123456)
            repo.warnings()
            repo.warnPost(99, 3)
            server.takeRequest().apply {
                assertEquals("POST", method)
                assertEquals("/api/v1/threads/42/mark-read", path)
                assertJson(this, """{"date":123456}""")
            }
            assertEquals("/api/v1/warnings", server.takeRequest().path)
            server.takeRequest().apply {
                assertEquals("POST", method)
                assertEquals("/api/v1/posts/99/warn", path)
                assertJson(this, """{"warning_definition_id":3}""")
            }
        }
    }

    @Test fun profileWriteRequiresExactScope() {
        MockWebServer().use { server ->
            server.start()
            val repo = TuiVozRepository(server.url("/").toString())
            server.enqueue(ok("""{"scopes":"profile_post:read post:write"}"""))
            server.enqueue(ok("""{"scopes":"profile_post:read profile_post:write"}"""))
            assertFalse(repo.hasProfileWriteScope())
            assertTrue(repo.hasProfileWriteScope())
            assertEquals("/api/v1/config", server.takeRequest().path)
            assertEquals("/api/v1/config", server.takeRequest().path)
        }
    }

    @Test fun categoriesGroupForumsAndSearchForumsHaveTheirOwnEndpoint() {
        MockWebServer().use { server ->
            server.start()
            val repo = TuiVozRepository(server.url("/").toString())
            server.enqueue(ok("""{"nodes":[
                {"node_id":2,"parent_node_id":1,"node_type_id":"Forum","type_data":{"can_create_thread":true}},
                {"node_id":1,"node_type_id":"Category"},
                {"node_id":3,"parent_node_id":2,"node_type_id":"SearchForum"}]}"""))
            val nodes = repo.nodeEntries()
            assertEquals(listOf(1L, 2L, 3L), nodes.map { it.id })
            assertEquals(listOf(0, 1, 2), nodes.map { it.depth })
            assertTrue(nodes[1].canCreate)
            assertFalse(nodes[2].canCreate)
            assertThrows(IllegalStateException::class.java) { repo.nodeThreads(nodes.first(), 1) }
            server.enqueue(ok("{}"))
            repo.nodeThreads(nodes.last(), 2)
            assertEquals("/api/v1/nodes", server.takeRequest().path)
            assertEquals("/api/v1/search-forums/3/threads?page=2", server.takeRequest().path)
        }
    }

    @Test fun queryOmitsEmptyAndEncodesArraysAndBooleans() {
        val value = TuiVozApi("https://example.test").query(mapOf("empty" to "", "ids" to listOf(1, 2), "unread" to true))
        assertEquals("ids%5B%5D=1&ids%5B%5D=2&unread=1", value)
    }

    @Test fun writesUseJsonAndDeletesUseQueryParameters() {
        MockWebServer().use { server ->
            server.start()
            repeat(2) { server.enqueue(ok("{}")) }
            val api = TuiVozApi(server.url("/").toString(), fixture = true)
            api.call("/api/v1/conversations", "POST", mapOf("recipient_ids" to listOf(12, 34), "message" to "a & b", "notify" to false))
            val write = server.takeRequest()
            assertEquals("POST", write.method)
            assertEquals("/api/v1/conversations", write.path)
            assertEquals("application/json", write.getHeader("Accept"))
            assertTrue(write.getHeader("Content-Type")!!.startsWith("application/json"))
            assertJson(write, """{"recipient_ids":[12,34],"message":"a & b","notify":false}""")
            api.call("/api/v1/attachments/7", "DELETE", mapOf("key" to "a/b"))
            val deletion = server.takeRequest()
            assertEquals("DELETE", deletion.method)
            assertEquals("/api/v1/attachments/7?key=a%2Fb", deletion.path)
            assertEquals(0L, deletion.bodySize)
        }
    }

    @Test fun sendsExchangeJsonUnchangedAndMultipartWithGeneratedBoundary() {
        MockWebServer().use { server ->
            server.start()
            repeat(2) { server.enqueue(ok("{}")) }
            val api = TuiVozApi(server.url("/").toString(), fixture = true)
            val payload = """{"code":"sample","verifier":"original"}"""
            api.call("/api/v1/auth/exchange", "POST", jsonBody = payload)
            val exchange = server.takeRequest()
            assertTrue(exchange.getHeader("Content-Type")!!.startsWith("application/json"))
            assertEquals(payload, exchange.body.readUtf8())
            api.upload("/api/v1/attachments", mapOf("key" to "staged-key"), "image.png", byteArrayOf(1, 2, 3), "image/png")
            val upload = server.takeRequest()
            assertTrue(upload.getHeader("Content-Type")!!.startsWith("multipart/form-data; boundary="))
            val body = upload.body.readUtf8()
            assertTrue(body.contains("name=\"key\"\r\n\r\nstaged-key"))
            assertTrue(body.contains("name=\"attachment\"; filename=\"image.png\""))
        }
    }

    @Test fun cancellingAttachmentUploadCancelsTheInFlightHttpCallWithoutReplay() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            val api = TuiVozApi(server.url("/").toString(), fixture = true)
            val upload = async(Dispatchers.IO) {
                api.uploadCancellable("/api/v1/attachments", mapOf("key" to "staged"), "image.png", byteArrayOf(1, 2, 3), "image/png")
            }
            val request = withContext(Dispatchers.IO) { server.takeRequest(2, TimeUnit.SECONDS) }
            assertNotNull("Upload request should reach the test server", request)
            upload.cancelAndJoin()
            assertTrue(upload.isCancelled)
            assertNull(server.takeRequest(200, TimeUnit.MILLISECONDS))
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun retainsPermissionErrorDetails() {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(failure(403, "missing_scope", "Permission required", """{"missing_scope":"profile_post:write"}"""))
            try {
                TuiVozApi(server.url("/").toString(), fixture = true).call("/api/v1/profile-posts", "POST", mapOf("message" to "test"))
                fail("Expected permission failure")
            } catch (failure: ApiError) {
                assertEquals(403, failure.status)
                assertEquals("missing_scope", failure.code)
                assertEquals("Permission required", failure.message)
                assertEquals("profile_post:write", failure.missingScope)
                assertTrue(failure.permissionDenied)
                assertFalse(failure.uncertain)
            }
        }
    }

    @Test fun droppedMalformedAndRejectedWritesRespectUncertaintyRules() {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
            try {
                TuiVozApi(server.url("/").toString(), fixture = true).call("/api/v1/posts", "POST", mapOf("message" to "send once"))
                fail("Expected uncertain result")
            } catch (failure: ApiError) {
                assertTrue(failure.uncertain)
                assertFalse(failure.definitivelyRejected)
            }
            assertNotNull(server.takeRequest(1, TimeUnit.SECONDS))
            assertNull(server.takeRequest(200, TimeUnit.MILLISECONDS))
            assertEquals(1, server.requestCount)

            val api = TuiVozApi(server.url("/").toString(), fixture = true)
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok":true}"""))
            val malformed = assertThrows(ApiError::class.java) { api.call("/api/v1/posts", "POST", mapOf("message" to "once")) }
            assertTrue(malformed.uncertain)
            assertFalse(malformed.definitivelyRejected)

            server.enqueue(failure(422, "invalid_message", "Bad message"))
            val rejected = assertThrows(ApiError::class.java) { api.call("/api/v1/posts", "POST", mapOf("message" to "bad")) }
            assertFalse(rejected.uncertain)
            assertTrue(rejected.definitivelyRejected)
            assertEquals("invalid_message", rejected.code)
            assertEquals(3, server.requestCount)
        }
    }

    @Test fun handlesV1FailureDetailsAndMalformedReads() {
        MockWebServer().use { server ->
            server.start()
            val api = TuiVozApi(server.url("/").toString(), fixture = true)
            server.enqueue(failure(403, "no_permission", "Forbidden"))
            val permission = assertThrows(ApiError::class.java) { api.call("/api/v1/alerts") }
            assertEquals("no_permission", permission.code)
            assertEquals("Forbidden", permission.message)
            server.enqueue(failure(502, "UPSTREAM_FAILURE", "Deployment unavailable"))
            val deployment = assertThrows(ApiError::class.java) { api.call("/api/v1/nodes") }
            assertEquals("UPSTREAM_FAILURE", deployment.code)
            assertEquals("Deployment unavailable", deployment.message)
            server.enqueue(MockResponse().setBody("not-json"))
            val malformed = assertThrows(IOException::class.java) { api.call("/api/v1/nodes") }
            assertTrue(malformed.message!!.contains("không hợp lệ", ignoreCase = true))
        }
    }

    @Test fun repositoryCoversV1MetadataReactionsSignalsAndMediaRoutes() {
        MockWebServer().use { server ->
            server.start()
            val repo = TuiVozRepository(server.url("/").toString())
            repeat(8) {
                server.enqueue(ok("""{"users":[{"username":" A "},{"username":"B"},{"username":"A"},{"username":"bad\u0001"}],
                    "id":"12345678","embed":"https://open.douyin.com/player/video?vid=12345678&autoplay=0",
                    "page":"https://www.douyin.com/video/12345678","provider":"Flickr","title":"Photo"}"""))
            }
            repo.me()
            repo.searchForum(9)
            repo.threadMeta(5)
            repo.attachmentMetadata(7)
            val names = repo.reactionUsers(3)
            assertEquals(listOf("A", "B"), names)
            repo.signals(listOf(mapOf("type" to "open", "thread_id" to 5)))
            repo.douyin("https://v.douyin.com/abc123")
            repo.oembed("flickr", "Abc123")
            assertEquals("/api/v1/me", server.takeRequest().path)
            assertEquals("/api/v1/search-forums/9", server.takeRequest().path)
            assertEquals("/api/v1/threads/5/meta", server.takeRequest().path)
            assertEquals("/api/v1/attachments/7", server.takeRequest().path)
            assertEquals("/api/v1/posts/3/reactions", server.takeRequest().path)
            val signals = server.takeRequest()
            assertEquals("POST", signals.method)
            assertEquals("/api/v1/signals", signals.path)
            assertJson(signals, """{"events":[{"type":"open","thread_id":5}]}""")
            assertEquals("/api/v1/douyin?url=https%3A%2F%2Fv.douyin.com%2Fabc123", server.takeRequest().path)
            assertEquals("/api/v1/oembed?site=flickr&key=Abc123", server.takeRequest().path)
        }
    }

    @Test fun sessionStatusMatchesServerAccountFields() {
        val status = Json { ignoreUnknownKeys = true }.decodeFromString<SessionStatus>("""{"loggedIn":true,"me":{"user_id":42,"username":"member","avatar_urls":{}},"accounts":[{"user_id":42,"username":"member"}]}""")
        assertTrue(status.loggedIn)
        assertEquals(42L, status.me!!.userId)
        assertEquals(status.me, status.accounts.single())
    }

    @Test fun oauthConfigParsesSpaceDelimitedScopesAndHostedFields() {
        val config = Json { ignoreUnknownKeys = true }.decodeFromString<OAuthConfig>(
            """{"siteUrl":"https://voz.vn","clientId":"client","redirectUri":"vozma26://oauth","scopes":"thread:read user:read search:read","authorizeUrl":"https://proxy.test/api/v1/auth/mobile-login","apiBaseUrl":"https://proxy.test","directAuthorizeUrl":"https://voz.vn/oauth2/authorize","unknown":true}"""
        )
        assertEquals(listOf("thread:read", "user:read", "search:read"), config.scopes.split(Regex("\\s+")).filter(String::isNotBlank))
        assertEquals("https://proxy.test", config.apiBaseUrl)
        assertEquals("https://voz.vn/oauth2/authorize", config.directAuthorizeUrl)
    }

    @Test fun protectedAttachmentUsesDownloadProxy() {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse().setBody("binary"))
            assertEquals("binary", TuiVozApi(server.url("/").toString(), fixture = true).attachment(42, "image.png").decodeToString())
            assertEquals("/api/attachment-download?id=42&name=image.png", server.takeRequest().path)
        }
    }

    @Test fun existingWriteHelpersUseV1RoutesAndJsonBodies() {
        MockWebServer().use { server ->
            server.start()
            repeat(4) { server.enqueue(ok("{}")) }
            val repository = TuiVozRepository(server.url("/").toString())
            repository.react(7, 2)
            server.takeRequest().apply {
                assertEquals("POST", method)
                assertEquals("/api/v1/posts/7/react", path)
                assertJson(this, """{"reaction_id":2}""")
            }
            repository.bookmarkPost(7, true)
            server.takeRequest().apply {
                assertEquals("/api/v1/posts/7/bookmark", path)
                assertJson(this, """{"bookmark":true}""")
            }
            repository.watchThread(8, false)
            server.takeRequest().apply {
                assertEquals("/api/v1/threads/8/watch", path)
                assertJson(this, """{"watch":false}""")
            }
            repository.reportPost(7, "spam")
            server.takeRequest().apply {
                assertEquals("/api/v1/posts/7/report", path)
                assertJson(this, """{"message":"spam"}""")
            }
        }
    }

    @Test fun forumMoveTargetsExcludeNonForumNodes() {
        val forums = ApiPayloadReader.forumNodes("""{"nodes":[{"node_id":1,"node_type_id":"Category","title":"Cat"},{"node_id":2,"node_type_id":"Forum","title":"Forum A"},{"node_id":3,"node_type_id":"Forum","title":"Forum B"}]}""")
        assertEquals(listOf(2L, 3L), forums.map { it.id })
        assertEquals(listOf("Forum A", "Forum B"), forums.map { it.title })
    }

    @Test fun filterRowsRetainNestedUserDateAndStatistics() {
        val threads = ApiPayloadReader.threads("""{"threads":[{"thread_id":12,"title":"topic","username":"Member","User":{"username":"Member","register_date":1704067200,"reaction_score":84,"message_count":42}}]}""")
        assertEquals("Member", threads.single().author)
        assertEquals("1704067200", threads.single().filterFields["register_date"])
        assertEquals("200.0", threads.single().filterFields["react_ratio"])
        val posts = ApiPayloadReader.posts("""{"posts":[{"post_id":17,"message":"hello","User":{"username":"Writer","register_date":1700000000,"reaction_score":6,"message_count":3}}]}""")
        assertEquals("Writer", posts.single().author)
        assertEquals("6", posts.single().filterFields["reaction_score"])
        assertEquals("200.0", posts.single().filterFields["react_ratio"])
    }

    @Test fun moderationWritesUseV1RoutesAndJsonBodies() {
        MockWebServer().use { server ->
            server.start()
            repeat(6) { server.enqueue(ok("{}")) }
            val repository = TuiVozRepository(server.url("/").toString())
            repository.editPost(17, "[b]updated[/b]")
            val editPost = server.takeRequest()
            assertEquals("POST", editPost.method)
            assertEquals("/api/v1/posts/17", editPost.path)
            assertJson(editPost, """{"message":"[b]updated[/b]"}""")
            repository.deletePost(17)
            server.takeRequest().apply {
                assertEquals("DELETE", method)
                assertEquals("/api/v1/posts/17", path)
                assertEquals(0L, bodySize)
            }
            repository.updateThread(21, mapOf("discussion_open" to false))
            server.takeRequest().apply {
                assertEquals("/api/v1/threads/21", path)
                assertJson(this, """{"discussion_open":false}""")
            }
            repository.updateThread(21, mapOf("sticky" to true))
            server.takeRequest().apply {
                assertJson(this, """{"sticky":true}""")
            }
            repository.moveThread(21, 4, true)
            val move = server.takeRequest()
            assertEquals("/api/v1/threads/21/move", move.path)
            assertJson(move, """{"target_node_id":4,"starter_alert":true}""")
            repository.deleteThread(21, mapOf("starter_alert" to true, "hard_delete" to true))
            val delete = server.takeRequest()
            assertEquals("DELETE", delete.method)
            assertEquals("/api/v1/threads/21?starter_alert=1&hard_delete=1", delete.path)
            assertEquals(0L, delete.bodySize)
        }
    }

    @Test fun reactionParserNormalizesImageSourcesAndKeepsSelectionFilters() {
        val entries = ApiPayloadReader.reactions("""{"reactions":[
            {"reaction_id":1,"title":"Ưng","active":true,"image_url":"https://data.voz.vn/reactions/1.png"},
            {"reaction_id":2,"title":"Gạch","active":true,"image":{"url":"https://data.voz.vn/reactions/2.png"}},
            {"reaction_id":3,"title":"Haha","active":true,"emoji":"https://data.voz.vn/reactions/3.png"},
            {"reaction_id":4,"title":"Off","active":false,"image_url":"https://data.voz.vn/reactions/4.png"}
        ]}""")
        assertEquals(listOf(1L, 2L, 3L), entries.map { it.id })
        assertEquals("https://data.voz.vn/reactions/1.png", entries[0].emoji)
        assertEquals("https://data.voz.vn/reactions/2.png", entries[1].emoji)
        assertEquals("https://data.voz.vn/reactions/3.png", entries[2].emoji)
        val primary = vn.tuivoz.app.ui.components.selectPrimaryReactions(entries)
        assertEquals("Ưng", primary.up?.title)
        assertEquals("Gạch", primary.down?.title)
        assertEquals(listOf("Haha"), primary.extras.map { it.title })
    }
}
