package com.vylexai.app.data.tasks

import com.jakewharton.retrofit2.converter.kotlinx.serialization.asConverterFactory
import com.vylexai.app.data.net.VylexApi
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import retrofit2.Retrofit

class TaskRepositoryTest {
    private val server = MockWebServer()
    private lateinit var repo: TaskRepository

    @Before
    fun setUp() {
        server.start()
        val json = Json {
            ignoreUnknownKeys = true
            explicitNulls = false
            encodeDefaults = true
        }
        val api = Retrofit.Builder()
            .baseUrl(server.url("/"))
            .client(OkHttpClient())
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
            .create(VylexApi::class.java)
        repo = TaskRepositoryImpl(api, json)
    }

    @After fun tearDown() = server.shutdown()

    @Test fun `empty queue - 200 null - is no task, not an error`() = runTest {
        server.enqueue(jsonResponse("null"))
        assertNull(repo.nextTask("device-1234"))
        assertEquals("/tasks/next?device_id=device-1234", server.takeRequest().path)
    }

    @Test fun `calibration task decodes unchanged`() = runTest {
        server.enqueue(
            jsonResponse(
                """
                {"task_id":"5d0c4d3e-0000-4000-8000-000000000001",
                 "job_id":"5d0c4d3e-0000-4000-8000-000000000002",
                 "task_type":"image_classification","model_ref":"mobilenet_v1_quant",
                 "input_ref":"local:pizza","deadline":null,"reward_bsai":"0.002"}
                """.trimIndent()
            )
        )
        val task = repo.nextTask("device-1234")!!
        assertEquals("local:pizza", task.inputRef)
        assertEquals("image_classification", task.taskType)
        assertEquals("mobilenet_v1_quant", task.modelRef)
        assertEquals("0.002", task.rewardBsai)
    }

    private fun jsonResponse(body: String) = MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "application/json")
        .setBody(body)
}
