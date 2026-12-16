import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer

internal class StubHttpClient(
    private val statusCode: Int = 200,
    private val responseContentType: String = "application/json",
    private val respond: (Request) -> String = { "{}" }
) {
    val requestedContentTypes = mutableListOf<String>()
    val requestedUrls = mutableListOf<String>()
    val requestedMethods = mutableListOf<String>()
    val requestedBodies = mutableListOf<String>()

    val client: OkHttpClient = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        requestedUrls.add(request.url.toString())
        requestedMethods.add(request.method)
        requestedContentTypes.add(request.body?.contentType()?.let { "${it.type}/${it.subtype}" } ?: "")
        requestedBodies.add(request.body?.let { body -> Buffer().also { buffer -> body.writeTo(buffer) }.readUtf8() } ?: "")
        Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(statusCode)
            .message("stub")
            .body(respond(request).toResponseBody(responseContentType.toMediaType()))
            .build()
    }.build()
}
