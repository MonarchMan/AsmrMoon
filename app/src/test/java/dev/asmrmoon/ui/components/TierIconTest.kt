package dev.asmrmoon.ui.components

import com.google.gson.Gson
import dev.asmrmoon.R
import dev.asmrmoon.model.Author
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 图标只按站点等级编号选择，缺失或新增等级时不能借用已有图标。 */
class TierIconTest {
    @Test fun usesSiteOrder() {
        assertEquals(listOf(R.drawable.ic_tier_moonbase, R.drawable.ic_tier_falcon_5,
            R.drawable.ic_tier_falcon_9, R.drawable.ic_tier_starship), (1..4).map(::tierDrawable))
    }

    @Test fun missingAndUnknownTiersHaveNoIcon() {
        listOf(null, -1, 0, 5, 9999).forEach { assertNull(tierDrawable(it)) }
    }

    @Test fun commentTierIsOptional() {
        val gson = Gson()
        val author = gson.fromJson("""{"name":"测试","kind":"user","tier":3}""", Author::class.java)
        assertEquals(R.drawable.ic_tier_falcon_9, tierDrawable(author.tier))
        assertNull(gson.fromJson("""{"name":"访客"}""", Author::class.java).tier)
    }
}
