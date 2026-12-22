package com.diploma.platform.platformapi.pipeline;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Test;

class JavaSdkPackageFactoryTest {

    @Test
    void generatesStableDigestAndSdkSources() throws Exception {
        JavaSdkPackageFactory factory = new JavaSdkPackageFactory(new ObjectMapper());
        String yaml = "apiVersion: connector.diploma/v1\nkind: Connector\n";

        JavaSdkPackageFactory.GeneratedPackage first = factory.generate("openweather-current", yaml, null);
        JavaSdkPackageFactory.GeneratedPackage second = factory.generate("openweather-current", yaml, null);

        assertThat(first.digest()).isEqualTo(second.digest()).startsWith("sha256:");
        assertThat(first.files()).extracting(JavaSdkPackageFactory.PackageFile::path)
                .contains("pom.xml", "manifest.yaml", "src/main/java/com/diploma/generated/OpenweatherCurrentConnector.java");
        assertThat(new String(first.bytes())).contains("JAVA_SDK").contains(first.digest());
    }
}
