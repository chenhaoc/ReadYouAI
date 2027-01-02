package me.ash.reader.infrastructure.net.openai

import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Streaming
import java.util.concurrent.TimeUnit

interface OpenAiApiService {
    @GET("models")
    suspend fun getModels(): Response<ModelsResponse>

    @POST("chat/completions")
    suspend fun createChatCompletion(
        @Body request: ChatCompletionRequest
    ): Response<ChatCompletionResponse>

    @POST("responses")
    suspend fun createRawResponse(
        @Body request: OpenAiResponsesRequest
    ): Response<ResponseBody>

    @Streaming
    @POST("responses")
    suspend fun createStreamingResponse(
        @Body request: OpenAiResponsesRequest
    ): Response<ResponseBody>

    @Streaming
    @POST("chat/completions")
    suspend fun createStreamingChatCompletion(
        @Body request: ChatCompletionRequest
    ): Response<ResponseBody>

    companion object {
        private val sharedBaseClient: OkHttpClient by lazy { OkHttpClient() }

        fun getInstance(
            baseUrl: String,
            apiKey: String,
            timeoutSeconds: Long = 30L,
            callTimeoutSeconds: Long? = null,
            connectTimeoutSeconds: Long = 30L,
            retryOnConnectionFailure: Boolean = true,
        ): OpenAiApiService {
            val client =
                buildClient(
                    apiKey = apiKey,
                    timeoutSeconds = timeoutSeconds,
                    callTimeoutSeconds = callTimeoutSeconds,
                    connectTimeoutSeconds = connectTimeoutSeconds,
                    retryOnConnectionFailure = retryOnConnectionFailure,
                )

            return Retrofit.Builder()
                .baseUrl(normalizeBaseUrl(baseUrl))
                .client(client)
                .addConverterFactory(GsonConverterFactory.create())
                .build()
                .create(OpenAiApiService::class.java)
        }

        internal fun buildClient(
            apiKey: String,
            timeoutSeconds: Long = 30L,
            callTimeoutSeconds: Long? = null,
            connectTimeoutSeconds: Long = 30L,
            retryOnConnectionFailure: Boolean = true,
        ): OkHttpClient {
            val authInterceptor = Interceptor { chain ->
                val originalRequest: Request = chain.request()
                val requestBuilder: Request.Builder = originalRequest.newBuilder()
                    .header("Content-Type", "application/json")
                if (apiKey.isNotBlank()) {
                    requestBuilder.header("Authorization", "Bearer $apiKey")
                }

                val request: Request = requestBuilder.build()
                chain.proceed(request)
            }

            val clientBuilder = sharedBaseClient.newBuilder()
                .addInterceptor(authInterceptor)
                .connectTimeout(connectTimeoutSeconds, TimeUnit.SECONDS)
                .readTimeout(timeoutSeconds, TimeUnit.SECONDS)
                .writeTimeout(timeoutSeconds, TimeUnit.SECONDS)
                .retryOnConnectionFailure(retryOnConnectionFailure)
            if (callTimeoutSeconds != null) {
                clientBuilder.callTimeout(callTimeoutSeconds, TimeUnit.SECONDS)
            }
            return clientBuilder.build()
        }

        internal fun normalizeBaseUrl(baseUrl: String): String =
            baseUrl.trim().trimEnd('/').takeIf { it.isNotBlank() }?.let { "$it/" }
                ?: "https://api.openai.com/v1/"
    }
}
