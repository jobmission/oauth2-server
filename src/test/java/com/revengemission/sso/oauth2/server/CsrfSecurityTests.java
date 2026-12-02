package com.revengemission.sso.oauth2.server;

import com.revengemission.sso.oauth2.server.config.CustomAccessDeniedHandler;
import com.revengemission.sso.oauth2.server.config.CustomAuthenticationFailureHandler;
import com.revengemission.sso.oauth2.server.config.CustomAuthenticationSuccessHandler;
import com.revengemission.sso.oauth2.server.config.DefaultSecurityConfig;
import com.revengemission.sso.oauth2.server.domain.UserAccount;
import com.revengemission.sso.oauth2.server.service.CaptchaService;
import com.revengemission.sso.oauth2.server.service.LoginHistoryService;
import com.revengemission.sso.oauth2.server.service.UserAccountService;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.stereotype.Controller;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.spring6.templateresolver.SpringResourceTemplateResolver;
import org.thymeleaf.spring6.view.ThymeleafViewResolver;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class CsrfSecurityTests {

    private AnnotationConfigWebApplicationContext context;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        context = new AnnotationConfigWebApplicationContext();
        context.setServletContext(new MockServletContext());
        context.register(TestConfig.class);
        context.refresh();
        mvc = MockMvcBuilders.webAppContextSetup(context)
            .addFilters(context.getBean(FilterChainProxy.class))
            .build();
    }

    @AfterEach
    void tearDown() {
        context.close();
    }

    @Test
    void loginRequiresTokenRenderedByLoginPage() throws Exception {
        MvcResult page = mvc.perform(get("/signIn")).andExpect(status().isOk()).andReturn();
        CsrfToken token = tokenFrom(page);
        MockHttpSession session = (MockHttpSession) page.getRequest().getSession(false);
        assertTrue(page.getResponse().getContentAsString().contains("name=\"_csrf\""));
        assertTrue(page.getResponse().getContentAsString().contains(token.getToken()));

        mvc.perform(post("/security_check").session(session)
                .param("username", "test-user").param("password", "test-password"))
            .andExpect(status().isForbidden());
        mvc.perform(post("/security_check").session(session)
                .param("username", "test-user").param("password", "test-password")
                .param(token.getParameterName(), token.getToken()))
            .andExpect(status().isOk());
        verify(context.getBean(CustomAuthenticationSuccessHandler.class))
            .onAuthenticationSuccess(any(), any(), any());
    }

    @Test
    void necessaryPagesRenderTokensAndWritesRejectMissingOrInvalidTokens() throws Exception {
        String[][] routes = {
            {"/signUp", "/signUp"},
            {"/user/changePwd", "/user/changePwd"},
            {"/user/profile", "/user/profile"},
            {"/management/user/master", "/management/user/details"},
            {"/management/client/master", "/management/client/details"}
        };
        for (String[] route : routes) {
            MockHttpSession session = authenticatedSession();
            MvcResult page = mvc.perform(get(route[0]).session(session))
                .andExpect(status().isOk()).andReturn();
            CsrfToken token = tokenFrom(page);
            String html = page.getResponse().getContentAsString();
            assertTrue(html.contains("name=\"_csrf\""), route[0]);
            assertTrue(html.contains(token.getToken()), route[0]);
            assertFalse(html.contains("href=\"/logout\""), route[0]);
            if (route[0].startsWith("/management/") || route[0].equals("/signUp")) {
                assertTrue(html.contains("'X-CSRF-TOKEN': \"" + token.getToken() + "\""), route[0]);
            }

            mvc.perform(post(route[1]).session(session)).andExpect(status().isForbidden());
            mvc.perform(post(route[1]).session(session)
                    .header(token.getHeaderName(), "invalid-token"))
                .andExpect(status().isForbidden());
            mvc.perform(post(route[1]).session(session)
                    .param(token.getParameterName(), token.getToken()))
                .andExpect(status().isOk()).andExpect(content().string("accepted"));
            if (route[0].startsWith("/management/")) {
                mvc.perform(post(route[1]).session(session)
                        .header(token.getHeaderName(), token.getToken()))
                    .andExpect(status().isOk()).andExpect(content().string("accepted"));
            }
        }
    }

    @Test
    void captchaPostsAcceptHeaderTokenButRejectMissingToken() throws Exception {
        MvcResult page = mvc.perform(get("/signIn")).andExpect(status().isOk()).andReturn();
        CsrfToken token = tokenFrom(page);
        MockHttpSession session = (MockHttpSession) page.getRequest().getSession(false);
        assertTrue(page.getResponse().getContentAsString().contains("requestHeaders:"));
        assertTrue(page.getResponse().getContentAsString()
            .contains("'X-CSRF-TOKEN': \"" + token.getToken() + "\""));
        for (String path : List.of("/captcha/gen", "/captcha/check")) {
            mvc.perform(post(path).session(session)).andExpect(status().isForbidden());
            mvc.perform(post(path).session(session).header(token.getHeaderName(), token.getToken()))
                .andExpect(status().isOk()).andExpect(content().string("accepted"));
        }
    }

    @Test
    void logoutRequiresPostWithTokenAndInvalidatesSession() throws Exception {
        MockHttpSession session = authenticatedSession();
        MvcResult page = mvc.perform(get("/user/changePwd").session(session))
            .andExpect(status().isOk()).andReturn();
        CsrfToken token = tokenFrom(page);
        mvc.perform(get("/logout").session(session)).andExpect(status().isNotFound());
        assertFalse(session.isInvalid());
        mvc.perform(post("/logout").session(session)).andExpect(status().isForbidden());
        assertFalse(session.isInvalid());
        mvc.perform(post("/logout").session(session).param(token.getParameterName(), token.getToken()))
            .andExpect(redirectedUrl("/signIn?out"));
        assertTrue(session.isInvalid());
    }

    @Test
    void profileAndPasswordPagesRequireAuthentication() throws Exception {
        for (String path : List.of("/", "/user/profile", "/user/changePwd")) {
            mvc.perform(get(path)).andExpect(status().is3xxRedirection());
        }
    }

    private CsrfToken tokenFrom(MvcResult result) {
        return (CsrfToken) result.getRequest().getAttribute(CsrfToken.class.getName());
    }

    private MockHttpSession authenticatedSession() {
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,
            new SecurityContextImpl(UsernamePasswordAuthenticationToken.authenticated(
                "test-user", null, List.of(new SimpleGrantedAuthority("ROLE_SUPER")))));
        return session;
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @Import({DefaultSecurityConfig.class, CustomAccessDeniedHandler.class, PagesController.class})
    static class TestConfig {
        @Bean
        UserDetailsService userDetailsService(PasswordEncoder encoder) {
            return new InMemoryUserDetailsManager(User.withUsername("test-user")
                .password(encoder.encode("test-password")).authorities("ROLE_SUPER").build());
        }

        @Bean
        CaptchaService captchaService() {
            return mock(CaptchaService.class);
        }

        @Bean
        UserAccountService userAccountService() {
            return mock(UserAccountService.class);
        }

        @Bean
        LoginHistoryService loginHistoryService() {
            return mock(LoginHistoryService.class);
        }

        @Bean
        CustomAuthenticationFailureHandler failureHandler() {
            return mock(CustomAuthenticationFailureHandler.class);
        }

        @Bean
        CustomAuthenticationSuccessHandler successHandler() {
            return mock(CustomAuthenticationSuccessHandler.class);
        }

        @Bean
        ClientRegistrationRepository clientRegistrationRepository() {
            return new InMemoryClientRegistrationRepository(ClientRegistration.withRegistrationId("test")
                .clientId("test-client").clientSecret("test-secret")
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUri("{baseUrl}/login/oauth2/code/{registrationId}")
                .authorizationUri("https://example.invalid/authorize")
                .tokenUri("https://example.invalid/token")
                .userInfoUri("https://example.invalid/userinfo")
                .userNameAttributeName("id").build());
        }

        @Bean
        ThymeleafViewResolver viewResolver(ApplicationContext applicationContext) {
            SpringResourceTemplateResolver resolver = new SpringResourceTemplateResolver();
            resolver.setApplicationContext(applicationContext);
            resolver.setPrefix("classpath:/templates/");
            resolver.setSuffix(".html");
            resolver.setCharacterEncoding("UTF-8");
            SpringTemplateEngine engine = new SpringTemplateEngine();
            engine.setTemplateResolver(resolver);
            ThymeleafViewResolver viewResolver = new ThymeleafViewResolver();
            viewResolver.setTemplateEngine(engine);
            viewResolver.setCharacterEncoding("UTF-8");
            return viewResolver;
        }
    }

    @Controller
    static class PagesController {
        @GetMapping({"/", "/signIn", "/signUp", "/user/changePwd", "/user/profile",
            "/management/user/master", "/management/client/master"})
        String page(HttpServletRequest request, Model model) {
            model.addAttribute("userAccount", new UserAccount());
            return switch (request.getRequestURI()) {
                case "/signIn" -> "signIn";
                case "/signUp" -> "signUp";
                case "/user/changePwd" -> "changePwd";
                case "/management/user/master" -> "user/master";
                case "/management/client/master" -> "client/master";
                default -> "profile";
            };
        }

        @PostMapping({"/signUp", "/user/changePwd", "/user/profile",
            "/management/user/details", "/management/client/details", "/captcha/gen", "/captcha/check"})
        @ResponseBody
        String write() {
            return "accepted";
        }
    }
}
