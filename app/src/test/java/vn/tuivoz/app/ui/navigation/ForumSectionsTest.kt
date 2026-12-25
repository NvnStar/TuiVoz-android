/** Pure rules for forum eligibility, default navigation slots, pins, recents and identities. */
package vn.tuivoz.app.ui.navigation

import org.junit.Assert.*
import org.junit.Test
import vn.tuivoz.app.data.api.ForumEntry
import vn.tuivoz.app.data.api.ThreadEntry
import vn.tuivoz.app.data.preferences.ForumHomeCodec
import vn.tuivoz.app.data.preferences.ForumHomePreferences

class ForumSectionsTest {
    private fun forum(id: Long, title: String, type: String = "Forum", visible: Boolean = true) =
        ForumEntry(id, title, type = type, displayInList = visible)

    @Test fun eligibilityRejectsHiddenUnsupportedAndInvalidNodes() {
        assertTrue(isEligibleForum(forum(1, "Điểm báo")))
        assertTrue(isEligibleForum(forum(2, "Tin", type = "SearchForum")))
        assertFalse(isEligibleForum(forum(3, "Ẩn", visible = false)))
        assertFalse(isEligibleForum(forum(4, "Nhóm", type = "Category")))
        assertFalse(isEligibleForum(forum(5, "  ")))
        assertFalse(isEligibleForum(forum(0, "Không ID")))
        assertEquals(listOf(1L, 2L), eligibleForums(listOf(
            forum(1, "Điểm báo"), forum(3, "Ẩn", visible = false),
            forum(4, "Nhóm", type = "Category"), forum(2, "Tin", type = "SearchForum")
        )).map { it.id })
    }

    @Test fun defaultsResolveKnownIdsThenUniqueExactNormalizedTitles() {
        val known = resolveForumSlots(
            listOf(forum(33, "Điểm báo"), forum(17, "Chuyện trò linh tinh")),
            ForumHomePreferences()
        )
        assertEquals(listOf(33L, 17L), known.map { it.forumId })
        assertEquals(listOf(ForumSlotOrigin.DEFAULT, ForumSlotOrigin.DEFAULT), known.map { it.origin })
        assertEquals(ForumPresentation.NEWS, known[0].identity)
        assertEquals(ForumPresentation.CHAT, known[1].identity)
        assertEquals("Linh tinh", known[1].label)
        assertEquals("Chuyện trò linh tinh", known[1].accessibilityLabel)

        val renamedIds = resolveForumSlots(
            listOf(forum(90, "  ĐIỂM BÁO™ "), forum(91, "Chuyện trò linh tinh!"), forum(92, "Khác")),
            ForumHomePreferences()
        )
        assertEquals(listOf(90L, 91L), renamedIds.map { it.forumId })
        assertEquals(ForumPresentation.NEWS, renamedIds[0].identity)
        assertEquals(ForumPresentation.CHAT, renamedIds[1].identity)

        val accentless = resolveForumSlots(
            listOf(forum(100, "diem bao"), forum(101, "chuyen tro linh tinh")),
            ForumHomePreferences()
        )
        assertEquals(listOf(100L, 101L), accentless.map { it.forumId })
    }

    @Test fun missingAmbiguousAndUnsupportedDefaultsBecomeChooseActions() {
        val missing = resolveForumSlots(listOf(forum(1, "Khác")), ForumHomePreferences())
        assertTrue(missing.all { it.state == ForumSlotState.UNAVAILABLE })
        assertTrue(missing.all { it.label == CHOOSE_FORUM_LABEL })
        assertTrue(missing.all { it.forumId == null })

        val ambiguous = resolveForumSlots(
            listOf(forum(1, "Điểm báo"), forum(2, "Điểm báo!"), forum(17, "Chuyện trò linh tinh")),
            ForumHomePreferences()
        )
        assertEquals(ForumSlotState.UNAVAILABLE, ambiguous[0].state)
        assertEquals(ForumSlotState.RESOLVED, ambiguous[1].state)

        val hidden = resolveForumSlots(
            listOf(forum(33, "Điểm báo", visible = false), forum(17, "Chuyện trò linh tinh")),
            ForumHomePreferences()
        )
        assertEquals(ForumSlotState.UNAVAILABLE, hidden[0].state)
        assertEquals(17L, hidden[1].forumId)

        val duplicateTitle = resolveForumSlots(
            listOf(forum(33, "Điểm báo"), forum(17, "Chuyên trò", type = "Category")),
            ForumHomePreferences()
        )
        assertEquals(33L, duplicateTitle[0].forumId)
        assertEquals(ForumSlotState.UNAVAILABLE, duplicateTitle[1].state)
    }

    @Test fun explicitLiveIdsWinAndKeepRenamedTitle() {
        val slots = resolveForumSlots(
            listOf(forum(33, "Tin tức"), forum(44, "GPU"), forum(17, "Chuyện trò linh tinh")),
            ForumHomePreferences(firstForumId = 33, secondForumId = 44)
        )
        assertEquals(listOf(33L, 44L), slots.map { it.forumId })
        assertEquals(listOf("Tin tức", "GPU"), slots.map { it.title })
        assertEquals(listOf(ForumSlotOrigin.EXPLICIT, ForumSlotOrigin.EXPLICIT), slots.map { it.origin })
        assertEquals(ForumPresentation.NEWS, slots[0].identity)
        assertEquals(ForumPresentation.STANDARD, slots[1].identity)

        val stale = resolveForumSlots(
            listOf(forum(33, "Điểm báo"), forum(17, "Chuyện trò linh tinh")),
            ForumHomePreferences(firstForumId = 999, secondForumId = 17)
        )
        assertEquals(ForumSlotState.UNAVAILABLE, stale[0].state)
        assertEquals(999L, stale[0].requestedId)
        assertEquals(17L, stale[1].forumId)
        assertEquals("board:17", stale[1].key)
    }

    @Test fun defaultsSkipIdsAlreadyClaimedAndNeverDuplicateDestinations() {
        val slots = resolveForumSlots(
            listOf(forum(33, "Điểm báo"), forum(17, "Chuyện trò linh tinh"), forum(55, "Khác")),
            ForumHomePreferences(firstForumId = 17)
        )
        assertEquals(17L, slots[0].forumId)
        // Default chat cannot reuse the explicit board's ID; no destination is duplicated.
        assertEquals(ForumSlotState.UNAVAILABLE, slots[1].state)
        assertEquals(1, slots.mapNotNull { it.forumId }.distinct().size)

        val collision = resolveForumSlots(
            listOf(forum(33, "Điểm báo"), forum(17, "Chuyện trò linh tinh")),
            ForumHomePreferences(secondForumId = 33)
        )
        assertEquals(ForumSlotState.UNAVAILABLE, collision[0].state)
        assertEquals(33L, collision[1].forumId)
        assertEquals(1, collision.mapNotNull { it.forumId }.distinct().size)
    }

    @Test fun loadingIsDistinctFromUnavailableAndPreservesSavedIds() {
        val loading = resolveForumSlots(null, ForumHomePreferences(secondForumId = 42), loading = true)
        assertTrue(loading.all { it.state == ForumSlotState.LOADING })
        assertEquals(42L, loading[1].requestedId)
        val eventuallyUnavailable = resolveForumSlots(emptyList(), ForumHomePreferences(secondForumId = 42))
        assertTrue(eventuallyUnavailable.all { it.state == ForumSlotState.UNAVAILABLE })
        assertEquals(42L, eventuallyUnavailable[1].requestedId)
    }

    @Test fun fourNavigationDestinationsKeepStableKeysAndShortLabels() {
        val slots = resolveForumSlots(
            listOf(forum(33, "Điểm báo"), forum(17, "Chuyện trò linh tinh")),
            ForumHomePreferences()
        )
        val destinations = forumNavigationDestinations(slots)
        assertEquals(listOf("forums", "board:33", "board:17", "inbox"), destinations.map { it.key })
        assertEquals(listOf("Diễn đàn", "Điểm báo", "Linh tinh", "Hộp thư"), destinations.map { it.label })
        assertEquals("Chuyện trò linh tinh", destinations[2].accessibilityLabel)

        val missing = forumNavigationDestinations(resolveForumSlots(emptyList(), ForumHomePreferences(secondForumId = 77)))
        assertEquals(listOf("forums", "choose:0", "choose:1", "inbox"), missing.map { it.key })
        assertEquals(ForumSlotState.UNAVAILABLE, missing[2].state)
        assertEquals(77L, resolveForumSlots(emptyList(), ForumHomePreferences(secondForumId = 77))[1].requestedId)
    }

    @Test fun pinsCapAtSixReorderResetAndIndependentlyKeepSlots() {
        var home = ForumHomePreferences()
        for (id in 1L..7L) home = home.pin(id)
        assertEquals((1L..6L).toList(), home.pinnedIds)
        assertEquals(home, home.pin(1))
        assertEquals(home, home.pin(9))
        home = home.movePin(3, up = true)
        assertEquals(listOf(1L, 3L, 2L, 4L, 5L, 6L), home.pinnedIds)
        home = home.movePin(1, up = true)
        assertEquals(listOf(1L, 3L, 2L, 4L, 5L, 6L), home.pinnedIds)
        home = home.unpin(3)
        assertEquals(listOf(1L, 2L, 4L, 5L, 6L), home.pinnedIds)
        assertEquals(home, home.pin(0))
        assertEquals(home, home.pin(-2))
        assertEquals(listOf(6L, 5L, 4L, 3L, 2L, 1L), home.reorderPins(listOf(6, 5, 6, 4, 3, 2, 1, 7)).pinnedIds)
    }

    @Test fun slotsSwapResetAndRejectDuplicateExplicitAssignment() {
        val home = ForumHomePreferences(firstForumId = 33, secondForumId = 17)
        assertEquals(listOf(17L, 33L), home.swapSlots().let { listOf(it.firstForumId, it.secondForumId) })
        assertNull(home.resetSlots().firstForumId)
        assertNull(home.resetSlots().secondForumId)
        assertEquals(home, home.assignSlot(0, 17))
        assertEquals(listOf(44L, 17L), home.assignSlot(0, 44).let { listOf(it.firstForumId, it.secondForumId) })
    }

    @Test fun resolvedSwapMaterializesDefaultsAndUnavailableChoices() {
        val nodes = listOf(forum(33, "Điểm báo"), forum(17, "Chuyện trò linh tinh"), forum(50, "GPU"))
        val defaults = resolveForumSlots(nodes, ForumHomePreferences())
        assertEquals(ForumHomePreferences(firstForumId = 17, secondForumId = 33),
            ForumHomePreferences().swapResolvedSlots(defaults))

        // Slot 1 is explicitly GPU while slot 2 still shows the default Chat board.
        val mixedHome = ForumHomePreferences(firstForumId = 50)
        val mixed = resolveForumSlots(nodes, mixedHome)
        assertEquals(ForumHomePreferences(firstForumId = 17, secondForumId = 50),
            mixedHome.swapResolvedSlots(mixed))

        // A saved board that vanished from the directory stays selected for the picker.
        val staleHome = ForumHomePreferences(firstForumId = 999)
        val stale = resolveForumSlots(nodes, staleHome)
        assertEquals(listOf(999L, 17L), stale.map { it.requestedId })
        assertEquals(ForumHomePreferences(firstForumId = 17, secondForumId = 999),
            staleHome.swapResolvedSlots(stale))

        val loadingHome = ForumHomePreferences(secondForumId = 42)
        val loading = resolveForumSlots(null, loadingHome, loading = true)
        assertEquals(ForumHomePreferences(firstForumId = 42, secondForumId = null),
            loadingHome.swapResolvedSlots(loading))
    }

    @Test fun presentationUsesResolvedIdentityAndExactTitlesOnly() {
        assertEquals(ForumPresentation.NEWS, forumPresentation(33, "Đổi tên"))
        assertEquals(ForumPresentation.CHAT, forumPresentation(17, "Đổi tên"))
        assertEquals(ForumPresentation.NEWS, forumPresentation(99, "Điểm báo"))
        assertEquals(ForumPresentation.CHAT, forumPresentation(99, "chuyen tro linh tinh"))
        assertEquals(ForumPresentation.STANDARD, forumPresentation(99, "Điểm báo thể thao"))
        assertEquals(ForumPresentation.STANDARD, forumPresentation(2, "GPU"))
    }

    @Test fun loadedTopicFinderMatchesTitleAndPrefixInOrderAndSkipsExcluded() {
        val rows = listOf(
            ThreadEntry(1, "Điểm báo sáng", prefix = "Tin tức"),
            ThreadEntry(2, "GPU mới", prefix = "Hỏi đáp"),
            ThreadEntry(3, "Kinh tế", prefix = "Tin tức"),
            ThreadEntry(4, "   ", prefix = "Khác")
        )
        assertEquals(listOf(1L), filterLoadedTopics(rows, "diem bao").map { it.id })
        assertEquals(listOf(1L, 3L), filterLoadedTopics(rows, "tin tuc").map { it.id })
        assertEquals(listOf(2L), filterLoadedTopics(rows, "gpu").map { it.id })
        assertEquals(listOf(1L), filterLoadedTopics(rows, "tin", excludedIds = setOf(3L)).map { it.id })
        assertTrue(filterLoadedTopics(rows, "khong co").isEmpty())
        assertEquals(listOf(3L, 1L), filterLoadedTopics(listOf(rows[2], rows[1], rows[0]), "tin").map { it.id })
        assertEquals(listOf(1L, 2L, 3L, 4L), filterLoadedTopics(rows, "").map { it.id })
    }

    @Test fun forumHomeCodecRejectsBrokenRecordsAndNormalizesDecodedIds() {
        val encoded = ForumHomeCodec.encode(ForumHomePreferences(
            firstForumId = -1, secondForumId = 0,
            pinnedIds = listOf(0, 50, 50, 51)
        ))
        assertEquals(ForumHomePreferences(pinnedIds = listOf(50, 51)),
            ForumHomeCodec.decode(encoded))
        assertThrows(IllegalArgumentException::class.java) { ForumHomeCodec.decode("{broken") }
    }

    @Test fun forumHomeCodecDropsLegacyRecentsAndKeepsPinsAndSlots() {
        val decoded = ForumHomeCodec.decode(
            """{"firstForumId":33,"pinnedIds":[50,51],"recentIds":[17],"pinsExpanded":false}"""
        )
        assertEquals(ForumHomePreferences(firstForumId = 33, pinnedIds = listOf(50, 51)), decoded)
        assertFalse(ForumHomeCodec.encode(decoded).contains("recentIds"))
    }

    @Test fun normalizedTitlesCollapseWhitespaceAccentsAndTrimPunctuation() {
        assertEquals("diem bao", normalizeForumTitle("  ĐIỂM   BÁO™  "))
        assertEquals("chuyen tro linh tinh", normalizeForumTitle("“Chuyện trò linh tinh!”"))
        assertEquals(normalizeForumTitle("C++"), normalizeForumTitle("  c++  "))
        assertEquals("diem bao", normalizeForumTitle("Điểm báo"))
    }
}
