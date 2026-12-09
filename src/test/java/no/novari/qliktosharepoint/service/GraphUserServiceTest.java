package no.novari.qliktosharepoint.service;

import com.azure.core.credential.AccessToken;
import com.azure.core.credential.TokenRequestContext;
import com.azure.identity.ClientSecretCredential;
import tools.jackson.databind.ObjectMapper;
import com.microsoft.graph.models.User;
import com.microsoft.graph.serviceclient.GraphServiceClient;
import com.microsoft.kiota.authentication.AnonymousAuthenticationProvider;
import no.novari.qliktosharepoint.cache.EntraCache;
import no.novari.qliktosharepoint.config.GraphProperties;
import okhttp3.*;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import reactor.core.publisher.Mono;

import okio.Buffer;
import java.time.OffsetDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class GraphUserServiceTest {

    @Test
    void graphSdk_readsUsersWithoutJjwt() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse()
                    .setHeader("Content-Type", "application/json")
                    .setBody("{\"value\":[{\"id\":\"guest-id\"}]}"));

            GraphServiceClient graph = new GraphServiceClient(
                    new AnonymousAuthenticationProvider(), new OkHttpClient());
            graph.getRequestAdapter().setBaseUrl(server.url("/v1.0").toString());

            assertThat(graph.users().get().getValue())
                    .extracting(User::getId)
                    .containsExactly("guest-id");
        }
    }

    @Test
    void inviteGuestUser_returnsInvitedUser_andCaches() throws Exception {
        GraphServiceClient graph = Mockito.mock(GraphServiceClient.class, Mockito.RETURNS_DEEP_STUBS);
        EntraCache entraCache = Mockito.mock(EntraCache.class);

        GraphProperties graphProps = new GraphProperties();
        graphProps.setInviteRedirectUrl("https://example.com");

        ClientSecretCredential credential = Mockito.mock(ClientSecretCredential.class);
        OkHttpClient ok = Mockito.mock(OkHttpClient.class);
        ObjectMapper om = new ObjectMapper();

        when(credential.getToken(any(TokenRequestContext.class)))
                .thenReturn(Mono.just(new AccessToken("tok", OffsetDateTime.now().plusHours(1))));

        String responseJson = """
            {"invitedUser":{"id":"guest-id"}}
        """;

        Response response = new Response.Builder()
                .request(new Request.Builder().url("https://graph.microsoft.com/v1.0/invitations").build())
                .protocol(Protocol.HTTP_1_1)
                .code(201)
                .message("Created")
                .body(ResponseBody.create(responseJson, MediaType.get("application/json")))
                .build();

        Call call = Mockito.mock(Call.class);
        when(call.execute()).thenReturn(response);
        when(ok.newCall(any(Request.class))).thenReturn(call);

        GraphUserService svc = new GraphUserService(graph, graphProps, entraCache, credential, ok, om);

        User out = svc.inviteGuestUser("a@b.com", "A B");

        assertThat(out.getId()).isEqualTo("guest-id");
        verify(entraCache).putGuest("a@b.com", "guest-id");

        ArgumentCaptor<Request> reqCap = ArgumentCaptor.forClass(Request.class);
        verify(ok).newCall(reqCap.capture());

        Request sent = reqCap.getValue();
        assertThat(sent.method()).isEqualTo("POST");
        assertThat(sent.url().toString()).isEqualTo("https://graph.microsoft.com/v1.0/invitations");
        assertThat(sent.header("Authorization")).isEqualTo("Bearer tok");
        assertThat(sent.header("Accept")).isEqualTo("application/json");

        verify(graph, never()).invitations();
    }

    @Test
    void inviteGuestUser_invitesXUsers_andCachesAll() {
        int userCount = 7;

        GraphServiceClient graph = Mockito.mock(GraphServiceClient.class, Mockito.RETURNS_DEEP_STUBS);
        EntraCache entraCache = Mockito.mock(EntraCache.class);

        GraphProperties graphProps = new GraphProperties();
        graphProps.setInviteRedirectUrl("https://example.com");

        ClientSecretCredential credential = Mockito.mock(ClientSecretCredential.class);
        OkHttpClient ok = Mockito.mock(OkHttpClient.class);
        ObjectMapper om = new ObjectMapper();

        when(credential.getToken(any(TokenRequestContext.class)))
                .thenReturn(Mono.just(new AccessToken("tok", OffsetDateTime.now().plusHours(1))));

        when(ok.newCall(any(Request.class))).thenAnswer(inv -> {
            Request req = inv.getArgument(0);

            Buffer buf = new Buffer();
            assertThat(req.body()).isNotNull();
            req.body().writeTo(buf);
            String body = buf.readUtf8();

            String email = extractEmailFromInviteBody(body);

            String responseJson = "{\"invitedUser\":{\"id\":\"guest-" + email + "\"}}";

            Response resp = new Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(201)
                    .message("Created")
                    .body(ResponseBody.create(responseJson, MediaType.get("application/json")))
                    .build();

            Call c = Mockito.mock(Call.class);
            when(c.execute()).thenReturn(resp);
            return c;
        });

        GraphUserService svc = new GraphUserService(graph, graphProps, entraCache, credential, ok, om);

        for (int i = 1; i <= userCount; i++) {
            String email = "user" + i + "@example.com";
            String name = "User " + i;

            User out = svc.inviteGuestUser(email, name);

            assertThat(out).isNotNull();
            assertThat(out.getId()).isEqualTo("guest-" + email);
        }

        verify(ok, times(userCount)).newCall(any(Request.class));
        verify(graph, never()).invitations();

        for (int i = 1; i <= userCount; i++) {
            String email = "user" + i + "@example.com";
            verify(entraCache).putGuest(email, "guest-" + email);
        }
    }

    private static String extractEmailFromInviteBody(String jsonBody) {
        int idx = jsonBody.indexOf("\"invitedUserEmailAddress\"");
        if (idx < 0) return null;

        int colon = jsonBody.indexOf(':', idx);
        int firstQuote = jsonBody.indexOf('"', colon + 1);
        int secondQuote = jsonBody.indexOf('"', firstQuote + 1);

        if (firstQuote < 0 || secondQuote < 0) return null;
        return jsonBody.substring(firstQuote + 1, secondQuote);
    }
}
