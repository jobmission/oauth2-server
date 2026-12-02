package com.revengemission.sso.oauth2.server;

import com.revengemission.sso.oauth2.server.utils.JsonUtil;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import tools.jackson.core.type.TypeReference;

import java.io.IOException;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withUnauthorizedRequest;

public class OAuth2Test {

    private Logger log = LoggerFactory.getLogger(this.getClass());


    private String issuerUrl = "http://localhost:8080";

    private RestClient client = RestClient.create();

    @Test
    public void getTokenSubmitsFormAndParsesResponse() throws IOException {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        client = builder.build();
        server.expect(requestTo(issuerUrl + "/oauth2/token"))
            .andExpect(method(HttpMethod.POST))
            .andExpect(content().contentType(MediaType.APPLICATION_FORM_URLENCODED))
            .andExpect(content().formDataContains(Map.of(
                "grant_type", "password", "scope", "user_info",
                "client_id", "SampleClientId", "client_secret", "tgb.258",
                "username", "zhangsan", "password", "tgb.258")))
            .andRespond(withSuccess(
                "{\"access_token\":\"access\",\"refresh_token\":\"refresh\"}", MediaType.APPLICATION_JSON));

        assertEquals(Map.of("access_token", "access", "refresh_token", "refresh"), getToken());
        server.verify();
    }

    @Test
    public void refreshTokenSubmitsFormAndPreservesHttpErrors() throws IOException {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        client = builder.build();
        server.expect(requestTo(issuerUrl + "/oauth/token"))
            .andExpect(method(HttpMethod.POST))
            .andExpect(content().contentType(MediaType.APPLICATION_FORM_URLENCODED))
            .andExpect(content().formDataContains(Map.of(
                "client_id", "SampleClientId", "client_secret", "tgb.258",
                "grant_type", "refresh_token", "refresh_token", "refresh+token")))
            .andRespond(withSuccess("{\"access_token\":\"renewed\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(issuerUrl + "/oauth/token"))
            .andRespond(withUnauthorizedRequest());

        assertEquals("renewed", refreshToken("refresh+token"));
        assertThrows(HttpClientErrorException.Unauthorized.class, () -> refreshToken("invalid"));
        server.verify();
    }

    @Test
    @Disabled
    public void encodePassword() {
        System.out.println("tgb.258------" + new BCryptPasswordEncoder().encode("tgb.258"));
    }


    @Test
    @Disabled
    public void flowTest() throws IOException {
        Map<String, String> result = getToken();

        log.info("token = " + result.get("access_token"));

        String newToken = refreshToken(result.get("refresh_token"));
        log.info("newToken = " + newToken);
    }


    public Map<String, String> getToken() throws IOException {

        String url = issuerUrl + "/oauth2/token";
//  请勿轻易改变此提交方式，大部分的情况下，提交方式都是表单提交
//  封装参数，千万不要替换为Map与HashMap，否则参数无法传递
        MultiValueMap<String, String> params = new LinkedMultiValueMap<>();
//  也支持中文
        params.add("grant_type", "password");
        params.add("scope", "user_info");
        params.add("client_id", "SampleClientId");
        params.add("client_secret", "tgb.258");
        params.add("username", "zhangsan");
        params.add("password", "tgb.258");
//  执行HTTP请求
        ResponseEntity<String> response = client.post()
            .uri(url)
            .contentType(MediaType.APPLICATION_FORM_URLENCODED)
            .body(params)
            .retrieve()
            .toEntity(String.class);

        String jsonString = response.getBody();
        log.info("getToken:" + jsonString);
        Map<String, String> result = JsonUtil.jsonStringToObject(jsonString, new TypeReference<Map<String, String>>() {
        });
//  输出结果
        return result;
    }


    public String refreshToken(String refresh_token) throws IOException {

        String url = issuerUrl + "/oauth/token";
//  请勿轻易改变此提交方式，大部分的情况下，提交方式都是表单提交
//  封装参数，千万不要替换为Map与HashMap，否则参数无法传递
        MultiValueMap<String, String> params = new LinkedMultiValueMap<>();
//  也支持中文
        params.add("client_id", "SampleClientId");
        params.add("client_secret", "tgb.258");
        params.add("grant_type", "refresh_token");
        params.add("refresh_token", refresh_token);
//  执行HTTP请求
        ResponseEntity<String> response = client.post()
            .uri(url)
            .contentType(MediaType.APPLICATION_FORM_URLENCODED)
            .body(params)
            .retrieve()
            .toEntity(String.class);
        String jsonString = response.getBody();
        log.info("refreshToken:" + jsonString);
        Map<String, String> result = JsonUtil.jsonStringToObject(response.getBody(), new TypeReference<Map<String, String>>() {
        });
//  输出结果
        return result.get("access_token");
    }


}
