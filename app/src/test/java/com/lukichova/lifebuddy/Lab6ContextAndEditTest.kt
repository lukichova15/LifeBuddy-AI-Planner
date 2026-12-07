package com.lukichova.lifebuddy

import com.google.gson.Gson
import com.google.gson.JsonParser
import com.lukichova.lifebuddy.data.PlanException
import com.lukichova.lifebuddy.data.PlanRepository
import com.lukichova.lifebuddy.data.api.LifeBuddyApi
import com.lukichova.lifebuddy.data.dto.AnalyzeRequestDto
import com.lukichova.lifebuddy.data.dto.AnalyzeResponseDto
import com.lukichova.lifebuddy.data.dto.EditRequestDto
import com.lukichova.lifebuddy.data.dto.EditResponseDto
import com.lukichova.lifebuddy.data.dto.PlanContextDto
import com.lukichova.lifebuddy.data.dto.PlanRequestDto
import com.lukichova.lifebuddy.data.dto.PlanResponseDto
import com.lukichova.lifebuddy.data.dto.TaskDto
import com.lukichova.lifebuddy.data.dto.WeatherDto
import com.lukichova.lifebuddy.data.dto.toDomainOrNull
import com.lukichova.lifebuddy.data.dto.toOutcomeOrNull
import com.lukichova.lifebuddy.model.Load
import com.lukichova.lifebuddy.model.Plan
import com.lukichova.lifebuddy.model.PlanTask
import com.lukichova.lifebuddy.model.Settings
import com.lukichova.lifebuddy.model.TaskType
import com.lukichova.lifebuddy.ui.buildPlanContext
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response

/** ЛР6: контекст плану (дім, транспорт, уточнення) і правки плану через чат. */
class Lab6ContextAndEditTest {
    private val gson = Gson()

    // ---------- запит ----------

    @Test
    fun planRequest_withoutContext_hasNoContextField() {
        val json = JsonParser.parseString(gson.toJson(PlanRequestDto("Пари", "07:00", "23:00"))).asJsonObject
        assertFalse(json.has("context"))
    }

    @Test
    fun planRequest_withContext_serializesAllFields() {
        val dto = PlanRequestDto(
            "Пари", "07:00", "23:00", null,
            PlanContextDto("площа Ринок 1", "Львів", "transit", "2026-12-08", mapOf("Сільпо" to "49.844,24.026")),
        )
        val ctx = JsonParser.parseString(gson.toJson(dto)).asJsonObject.getAsJsonObject("context")
        assertEquals("площа Ринок 1", ctx.get("home").asString)
        assertEquals("Львів", ctx.get("city").asString)
        assertEquals("transit", ctx.get("transport").asString)
        assertEquals("2026-12-08", ctx.get("date").asString)
        assertEquals("49.844,24.026", ctx.getAsJsonObject("places").get("Сільпо").asString)
    }

    @Test
    fun buildPlanContext_isNull_whenHomeAndCityEmpty() {
        assertNull(buildPlanContext(Settings(), "2026-12-08"))
        assertNull(buildPlanContext(Settings(home = "  ", city = ""), "2026-12-08"))
    }

    @Test
    fun buildPlanContext_usesSettings_andOmitsEmptyPlaces() {
        val ctx = buildPlanContext(Settings(home = " вул. Тестова 1 ", city = "Львів", transport = "bike"), "2026-12-08")!!
        assertEquals("вул. Тестова 1", ctx.home)
        assertEquals("bike", ctx.transport)
        assertNull(ctx.places)
        val withPlaces = buildPlanContext(Settings(city = "Львів", places = mapOf("Сільпо" to "1,2")), "2026-12-08")!!
        assertNull(withPlaces.home)
        assertEquals(mapOf("Сільпо" to "1,2"), withPlaces.places)
    }

    // ---------- відповідь з контекстом ----------

    @Test
    fun planResponse_contextIsMapped_andBrokenItemsAreSkipped() {
        val json = """
            {"day_start":"07:00","day_end":"23:00","advice":"ok","provider":"mock","processing_ms":5,
             "tasks":[{"title":"Дорога: Сихів","start":"10:00","end":"10:30","type":"flexible","load":"low","category":"commute"}],
             "warnings":[],"energy":[],
             "context":{"transport":"walk","travel_total_min":60,
               "trips":[{"task":"Спортзал","place":"Сихів","minutes":30,"source":"estimate"},{"task":null}],
               "weather":{"date":"2026-12-08","description":"Дощ","t_max":4.5,"rain_probability":80},
               "adjustments":["…"],
               "clarifications":[{"task":"Зайти в Сільпо","place":"Сільпо","reason":"ambiguous","question":"Котре?",
                  "options":[{"label":"Шевська","value":"49.8,24.0"},{"label":null,"value":"x"}]},{"question":null}]}}
        """.trimIndent()
        val plan = gson.fromJson(json, PlanResponseDto::class.java).toDomainOrNull("2026-12-08", "msg")!!
        val ctx = plan.context!!
        assertEquals(60, ctx.travelTotalMin)
        assertEquals(1, ctx.trips.size)
        assertTrue(ctx.trips[0].estimated)
        assertEquals(80, ctx.weather!!.rainProbability)
        assertEquals(1, ctx.clarifications.size)
        assertEquals(listOf("Шевська"), ctx.clarifications[0].options.map { it.label })
    }

    @Test
    fun planResponse_withoutContext_hasNullContext() {
        val json = """{"day_start":"07:00","day_end":"23:00","advice":"","provider":"mock","processing_ms":1,
            "tasks":[{"title":"А","start":"08:00","end":"09:00","type":"flexible","load":"low"}],"warnings":[],"energy":[]}"""
        assertNull(gson.fromJson(json, PlanResponseDto::class.java).toDomainOrNull("2026-12-08", "m")!!.context)
    }

    @Test
    fun savedPlanAndSettingsFromBeforeLab6_stillLoad() {
        val oldPlan = """{"date":"2026-12-08","dayStart":"07:00","dayEnd":"23:00","tasks":[],"warnings":[],
            "energy":[],"advice":"","provider":"mock","processingMs":1}"""
        assertNull(gson.fromJson(oldPlan, Plan::class.java).context)
        val oldSettings = """{"wakeTime":"08:00","sleepTime":"23:00","remindersEnabled":true,"reminderMinutes":5,"city":"Львів"}"""
        val s = gson.fromJson(oldSettings, Settings::class.java)
        assertEquals("", s.home)
        assertEquals("walk", s.transport)
        assertTrue(s.places.isEmpty())
    }

    // ---------- правки через чат ----------

    private fun task(title: String = "Спортзал", start: String = "18:00", end: String = "19:00") =
        TaskDto(title, start, end, "flexible", "medium", "leisure")

    @Test
    fun editResponse_applied_isMapped() {
        val out = EditResponseDto(true, "Переніс", listOf("Переніс"), listOf(task()), emptyList(), emptyList(), "mock")
            .toOutcomeOrNull()!!
        assertTrue(out.applied)
        assertEquals("Спортзал", out.tasks.single().title)
    }

    @Test
    fun editResponse_notApplied_keepsMessage() {
        val out = EditResponseDto(false, "Не зрозуміла", emptyList(), listOf(task()), null, null, "mock").toOutcomeOrNull()!!
        assertFalse(out.applied)
        assertEquals("Не зрозуміла", out.message)
    }

    @Test
    fun editResponse_brokenContract_isNull() {
        assertNull(EditResponseDto(null, "x", null, listOf(task()), null, null, null).toOutcomeOrNull())
        assertNull(EditResponseDto(true, "x", null, null, null, null, null).toOutcomeOrNull())
        assertNull(EditResponseDto(true, "x", null, listOf(task().copy(type = "magic")), null, null, null).toOutcomeOrNull())
    }

    private val samplePlan = Plan(
        date = "2026-12-08", dayStart = "07:00", dayEnd = "23:00",
        tasks = listOf(PlanTask("1", "Спортзал", "16:00", "17:00", TaskType.FLEXIBLE, Load.MEDIUM)),
        warnings = emptyList(), energy = emptyList(), advice = "", provider = "mock", processingMs = 1, fatigueLevel = 2,
    )

    private fun fakeApi(onEdit: suspend (EditRequestDto) -> EditResponseDto) = object : LifeBuddyApi {
        override suspend fun createPlan(request: PlanRequestDto): PlanResponseDto = error("Unused")
        override suspend fun analyze(request: AnalyzeRequestDto): AnalyzeResponseDto = error("Unused")
        override suspend fun editPlan(request: EditRequestDto): EditResponseDto = onEdit(request)
        override suspend fun weather(city: String): WeatherDto = error("Unused")
    }

    @Test
    fun repositoryEdit_sendsCurrentPlan() = runBlocking {
        var sent: EditRequestDto? = null
        val repo = PlanRepository(api = fakeApi { req ->
            sent = req
            EditResponseDto(true, "ok", listOf("ok"), listOf(task()), emptyList(), emptyList(), "mock")
        })
        val out = repo.editPlan(samplePlan, "  перенеси зал на 18:00 ")
        assertTrue(out.applied)
        assertNotNull(sent)
        assertEquals("перенеси зал на 18:00", sent!!.command)
        assertEquals(2, sent!!.fatigueLevel)
        assertEquals("Спортзал", sent!!.tasks.single().title)
    }

    @Test
    fun repositoryEdit_backendError_showsServerText() = runBlocking {
        val body = """{"error":"Команда не може бути порожньою","code":"validation_error"}"""
            .toResponseBody("application/json".toMediaType())
        val repo = PlanRepository(api = fakeApi { throw HttpException(Response.error<Any>(422, body)) })
        try {
            repo.editPlan(samplePlan, "x")
            fail("Очікувалась PlanException")
        } catch (e: PlanException) {
            assertEquals("Команда не може бути порожньою", e.userMessage)
        }
    }

    @Test
    fun repositoryEdit_badResponse_isControlledError() = runBlocking {
        val repo = PlanRepository(api = fakeApi { EditResponseDto(null, null, null, null, null, null, null) })
        try {
            repo.editPlan(samplePlan, "x")
            fail("Очікувалась PlanException")
        } catch (e: PlanException) {
            assertFalse(e.isNetworkError)
        }
    }

    // ---------- D41: адреса й поради ----------

    @Test
    fun contextTipsAndAddress_areMapped() {
        val json = """{"day_start":"07:00","day_end":"23:00","advice":"","provider":"mock","processing_ms":1,
            "tasks":[{"title":"Спортзал","start":"10:00","end":"11:00","type":"flexible","load":"medium"}],
            "warnings":[],"energy":[],
            "context":{"transport":"walk","travel_total_min":40,"weather":null,"clarifications":[],
              "trips":[{"task":"Спортзал","place":"спортзал","minutes":20,"source":"osrm","address":"Sport Life, Хуторівка 4"}],
              "tips":["Допиши назву спортзалу", null, " "]}}"""
        val ctx = gson.fromJson(json, PlanResponseDto::class.java).toDomainOrNull("2026-12-08", "m")!!.context!!
        assertEquals("Sport Life, Хуторівка 4", ctx.trips.single().address)
        assertFalse(ctx.trips.single().estimated)
        assertEquals(listOf("Допиши назву спортзалу"), ctx.tips)
    }
}
