package com.trabalho.gestao_acoes.security;

import org.springframework.test.context.ContextConfigurationAttributes;
import org.springframework.test.context.ContextCustomizer;
import org.springframework.test.context.ContextCustomizerFactory;
import org.springframework.test.context.support.TestPropertySourceUtils;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;

public class JwtTestContextCustomizerFactory implements ContextCustomizerFactory {
    private static final ContextCustomizer JWT_KEY = (context, config) -> {
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        TestPropertySourceUtils.addInlinedPropertiesToEnvironment(context,
                "app.auth.jwt-secret-base64=" + Base64.getEncoder().encodeToString(key));
    };

    @Override
    public ContextCustomizer createContextCustomizer(Class<?> testClass, List<ContextConfigurationAttributes> configurations) {
        return JWT_KEY;
    }
}
