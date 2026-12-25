/** Native node, malformed input and external scheme allowlist checks. */
package vn.tuivoz.app.ui.components

import org.junit.Assert.*
import org.junit.Test

class BBCodeRendererTest {
    @Test fun editorFormatsRecognizedWithoutExposingTags() {
        for (tag in "b i u s color size font heading indent left center right justify list * quote spoiler ispoiler url email img attach media embed user table tr td th".split(" ")) {
            val source = "[${tag.uppercase()}]Nội dung[/$tag]"
            val node = BBCodeRenderer.parse(source).single() as BBNode.Element
            assertEquals(tag, node.tag)
            assertEquals("Nội dung", BBCodeRenderer.text(node.children))
        }
        assertEquals("Tiêu đề\nSau", BBCodeRenderer.plainText("[HEADING=2][B]Tiêu đề[/B][/HEADING][HR][/HR]Sau"))
        assertEquals("Nội dung ẩn", BBCodeRenderer.plainText("[ISPOILER]secret[/ISPOILER]"))
    }

    @Test fun codeVariantsRemainLiteralAndDoNotSwallowTheNextBlock() {
        for (opening in listOf("CODE", "CODE=java", "CODE lang=\"kotlin\" title=\"Demo\"", "CODE = 'php'", "ICODE", "HTML", "PHP", "PLAIN")) {
            val tag = opening.takeWhile { it.isLetter() }
            val content = "[IMG]https://example.test/photo[/IMG][B]literal[/B]"
            val nodes = BBCodeRenderer.parse("[$opening]$content[/$tag][HEADING=1]After[/HEADING]")
            assertEquals(listOf(BBNode.Text(content)), (nodes.first() as BBNode.Element).children)
            assertEquals("heading", (nodes.last() as BBNode.Element).tag)
        }
    }
    @Test fun thumbnailMetadataAndLinkedImagesDoNotBecomeLiteralMarkup() {
        val root = BBCodeRenderer.parse("""[URL="https://example.org"][ATTACH type=full width='771px' data-id="42" alt="ảnh đại diện"]123[/ATTACH][/URL]""").single() as BBNode.Element
        val attachment = root.children.single() as BBNode.Element
        assertEquals("attach", attachment.tag)
        assertEquals("123", BBCodeRenderer.text(attachment.children))
    }
    @Test fun quotedReplyLinksAuthorAndPostWithoutRepeatingPreviousQuotes() {
        val post = vn.tuivoz.app.data.api.PostEntry(42, "Tên", "[quote]A[quote]B[/quote][/quote][b]Xin chào[/b]", mapOf("user_id" to "15"))
        assertEquals("[QUOTE=\"Tên, post: 42, member: 15\"]\n[b]Xin chào[/b]\n[/QUOTE]\n", BBCodeRenderer.quoteBlock(post))
    }
    @Test fun quoteBoundariesConsumeSeparatorsButPreserveParagraphsAndRawSource() {
        for (br in listOf("\n", "\r\n")) {
            val body = "first$br${br}second"
            val raw = "before$br[QUOTE]$br$body$br[/QUOTE]$br${br}reply"
            val nodes = BBCodeRenderer.parse(raw)
            val display = BBCodeRenderer.displayNodes(nodes, false)
            assertEquals(BBNode.Text("before"), display.first())
            assertEquals(BBNode.Text("reply"), display.last())
            val quote = display[1] as BBNode.Element
            assertSame(nodes[1], quote)
            assertEquals(listOf(BBNode.Text(body)), BBCodeRenderer.displayNodes(quote.children, true))
            assertEquals("$br$body$br", BBCodeRenderer.text(quote.children))
        }
    }

    @Test fun imagePlacementKeepsOnlySafeStickersInlineAndAttachmentsSeparate() {
        val image = "[IMG]https://images.invalid/p.gif[/IMG]"
        fun placements(raw: String): List<Boolean> {
            val nodes = BBCodeRenderer.parse(raw)
            return nodes.indices.filter { (nodes[it] as? BBNode.Element)?.tag in setOf("img", "attach") }
                .map { inlineSticker(nodes, it) }
        }
        assertEquals(listOf(false, false, false), placements("word $image $image $image"))
        assertEquals(listOf(false, false), placements("$image $image"))
        assertEquals(listOf(false), placements("$image after"))
        assertEquals(listOf(false), placements("[b]word[/b] $image"))
        assertEquals(listOf(false), placements("[b]word\n[/b] $image"))
        assertEquals(listOf(true), placements("[IMG size=\"80x80\"]https://images.invalid/s.gif[/IMG]"))
        assertEquals(listOf(true), placements("[IMG size=\"80x80\"]https://images.invalid/s.gif?a=1&amp;b=2[/IMG]"))
        assertEquals(listOf(false), placements("[IMG size=\"80x80\"]http://images.invalid/s.gif[/IMG]"))
        assertEquals(listOf(false), placements("[IMG size=\"80x80\"]javascript:alert(1)[/IMG]"))
        assertEquals(listOf(false), placements("[IMG size=\"80x80\"]https://voz.vn/attachments/a.45/[/IMG]"))
        assertEquals(listOf(false, false), placements("text\n$image\n$image\ntext"))
        assertEquals(listOf(false), placements("text [IMG]https://voz.vn/attachments/a.45/[/IMG]"))
        assertEquals(listOf(false), placements("text [ATTACH]45[/ATTACH]"))
    }

    @Test fun quoteSourceParsesAuthorAndPostWithoutLeakingMetadata() {
        assertEquals(QuoteSource("Tên", 42L), BBCodeRenderer.quoteSource("Tên, post: 42, member: 15"))
        assertEquals(QuoteSource("Tên, có phẩy", 42L), BBCodeRenderer.quoteSource("\"Tên, có phẩy\", post: 42, member: 15"))
        assertEquals(QuoteSource("Tên", 42L), BBCodeRenderer.quoteSource("'Tên', post: 42"))
        assertEquals(QuoteSource("Tên", null), BBCodeRenderer.quoteSource("Tên, member: 15"))
        assertEquals(QuoteSource("Tên", null), BBCodeRenderer.quoteSource("Tên, post: abc"))
        assertEquals(QuoteSource("Thành viên", null), BBCodeRenderer.quoteSource("Thành viên"))
        assertEquals(QuoteSource(null, 9L), BBCodeRenderer.quoteSource("post: 9"))
        assertEquals(QuoteSource(null, null), BBCodeRenderer.quoteSource("  "))
        assertEquals(QuoteSource(null, null), BBCodeRenderer.quoteSource(null))
    }
    @Test fun deployedAltAndWidthAttributesDoNotHideImages() {
        val nodes = BBCodeRenderer.parse("""[ATTACH type="full" width="771px" alt="ảnh chụp.webp"]3874022[/ATTACH][IMG alt="screenshot-2026-12-17.png"]https://cdn.test/a.png[/IMG]""")
        assertEquals(listOf("attach", "img"), nodes.map { (it as BBNode.Element).tag })
        assertEquals("3874022", BBCodeRenderer.text((nodes.first() as BBNode.Element).children))
        assertEquals("ảnh chụp.webp", (nodes.first() as BBNode.Element).alt)
        assertEquals("screenshot-2026-12-17.png", (nodes[1] as BBNode.Element).alt)
        assertEquals(3914524L, ImageDisplayOptions.vozAttachmentId("https://voz.vn/attachments/filename-webp.3914524/"))
        assertNull(ImageDisplayOptions.vozAttachmentId("https://voz.vn.example/attachments/filename-webp.3914524/"))
    }
    @Test fun blankAndControlOnlyLabelsUseNoAuthorDescription() {
        val nodes = BBCodeRenderer.parse("[IMG alt=\"  \"]a[/IMG][ATTACH alt='\u0007']1[/ATTACH]")
        assertNull((nodes[0] as BBNode.Element).alt)
        assertNull((nodes[1] as BBNode.Element).alt)
    }
    @Test fun deployedAttachmentUnfurlAndQuotedAttributes() {
        val nodes = BBCodeRenderer.parse("""[ATTACH type="full" size="720x405"]45[/ATTACH][URL unfurl="true"]https://example.org/[/URL][URL="https://example.org/post"]post[/URL]""")
        assertEquals(listOf("attach", "url", "url"), nodes.map { (it as BBNode.Element).tag })
        val link = nodes.last() as BBNode.Element
        assertEquals("https://example.org/post", BBCodeRenderer.safeExternalUrl(link.argument!!))
        assertEquals("45", BBCodeRenderer.text((nodes.first() as BBNode.Element).children))
    }
    @Test fun codePreservesExamplesWithoutMakingThemInteractive() {
        val source = """[b]text[/b][URL unfurl="true"]https://example.org/[/URL]"""
        val code = BBCodeRenderer.parse("[code]$source[/code]").single() as BBNode.Element
        assertEquals(listOf(BBNode.Text(source)), code.children)
    }
    @Test fun rendersStickerPickerImageSyntax() {
        val node = BBCodeRenderer.parse("""[IMG size="80x80"]https://i.imgur.com/abc.png[/IMG]""").single() as BBNode.Element
        assertEquals("img", node.tag)
        assertEquals("https://i.imgur.com/abc.png", BBCodeRenderer.text(node.children))
    }
    @Test fun parsesNestedQuotesSpoilersListsAndCode() {
        val nodes = BBCodeRenderer.parse("[quote=member][b]quoted[/b][/quote][spoiler]secret[/spoiler][list][*]one[*]two[/list][code]<script>literal</script>[/code]")
        assertEquals(listOf("quote", "spoiler", "list", "code"), nodes.filterIsInstance<BBNode.Element>().map { it.tag })
        assertEquals("secretone two<script>literal</script>".replace("one two", "onetwo"), BBCodeRenderer.text(nodes, stripQuotes = true))
    }
    @Test fun blocksUnsafeSchemesAndCredentials() {
        listOf("javascript:alert(1)", "file:///etc/passwd", "data:text/html,x", "https://user:pass@safe.test").forEach { assertNull(BBCodeRenderer.safeExternalUrl(it)) }
        assertEquals("https://safe.test/a", BBCodeRenderer.safeExternalUrl("https://safe.test/a"))
    }
    @Test fun malformedOrDeepInputRemainsBoundedAndLiteral() {
        assertEquals("<img src=x onerror=alert(1)>", BBCodeRenderer.plainText("<img src=x onerror=alert(1)>"))
        assertTrue(BBCodeRenderer.plainText("[quote]".repeat(5000) + "content").length < 200_000)
    }
    @Test fun reusedAttributeAndQuotePatternsKeepParserOutput() {
        repeat(3) { attempt ->
            val sources = listOf(
                """[IMG alt="screenshot-$attempt.png"]https://cdn.test/a.png[/IMG]""",
                """[ATTACH alt='ảnh đại diện']123[/ATTACH]""",
                """[ATTACH alt=plain.webp]456[/ATTACH]"""
            )
            val nodes = BBCodeRenderer.parse(sources.joinToString(""))
            assertEquals(listOf("img", "attach", "attach"), nodes.map { (it as BBNode.Element).tag })
            assertEquals("screenshot-$attempt.png", (nodes[0] as BBNode.Element).alt)
            assertEquals("ảnh đại diện", (nodes[1] as BBNode.Element).alt)
            assertEquals("plain.webp", (nodes[2] as BBNode.Element).alt)
            assertNull((BBCodeRenderer.parse("[IMG alt=\"  \"]a[/IMG]").single() as BBNode.Element).alt)
            assertEquals(QuoteSource("Tên, có phẩy", 42L), BBCodeRenderer.quoteSource("\"Tên, có phẩy\", post: 42, member: 15"))
        }
    }
}
