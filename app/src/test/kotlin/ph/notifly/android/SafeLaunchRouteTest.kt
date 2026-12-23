package ph.notifly.android

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SafeLaunchRouteTest {
    @Test fun acceptsOnlyPublishedRoutesAndBoundedIds() {
        for (route in listOf("home", "transactions?filter=review", "bill-review", "goals", "planner", "planner?tab=notes", "goal/1", "goal/9223372036854775807", "bill/12", "debt/42", "edit/0", "edit/42", "draft/81", "account/9223372036854775807", "weekly-summary", "weekly-summary?week=2026-10-12")) assertEquals(route, safeLaunchRoute(route))
        for (route in listOf("goal/0", "goal/-1", "goal/9223372036854775808", "goal/01", "goal/1/2", "planner?tab=x", "note-edit/1", "edit/00", "draft/0", "bill/-1", "bill/9223372036854775808", "unknown", "https://attacker.invalid", "", "weekly-summary?week=x", "weekly-summary?week=2026-10-12&x=1", "insights?start=2026-10-12&end=2026-10-18")) assertNull(safeLaunchRoute(route))
        assertNull(safeLaunchRoute(null))
    }
}
