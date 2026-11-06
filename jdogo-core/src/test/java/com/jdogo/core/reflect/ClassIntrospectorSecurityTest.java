package com.jdogo.core.reflect;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ClassIntrospectorSecurityTest {

    public record SimpleRecord(String name, int age) {}

    public static class MutablePojo {
        private String id;
        private double score;

        public MutablePojo() {}

        public String getId() { return id; }
        public void setId(String id) { this.id = id; }
        public double getScore() { return score; }
        public void setScore(double score) { this.score = score; }
    }

    public static class PrivateConstructorClass {
        private final String secret;

        private PrivateConstructorClass() {
            this.secret = "vault";
        }

        public String getSecret() { return secret; }
    }

    @Test
    @DisplayName("ClassIntrospector correctly inspects Java 17 records")
    void testInspectRecord() throws Exception {
        ClassDescriptor desc = ClassIntrospector.describe(SimpleRecord.class);
        assertThat(desc.isRecord()).isTrue();
        assertThat(desc.getProperties()).hasSize(2);
        assertThat(desc.getProperties().get(0).name()).isEqualTo("name");
        assertThat(desc.getProperties().get(1).name()).isEqualTo("age");

        SimpleRecord instance = (SimpleRecord) desc.newInstance("Alice", 30);
        assertThat(instance.name()).isEqualTo("Alice");
        assertThat(instance.age()).isEqualTo(30);
    }

    @Test
    @DisplayName("ClassIntrospector handles POJOs with getters and setters")
    void testInspectPojo() throws Exception {
        ClassDescriptor desc = ClassIntrospector.describe(MutablePojo.class);
        assertThat(desc.isRecord()).isFalse();
        assertThat(desc.getProperties()).hasSize(2);

        MutablePojo pojo = (MutablePojo) desc.newInstance();
        PropertyDescriptor idProp = desc.getProperty("id");
        PropertyDescriptor scoreProp = desc.getProperty("score");

        idProp.set(pojo, "user-42");
        scoreProp.set(pojo, 99.5);

        assertThat(pojo.getId()).isEqualTo("user-42");
        assertThat(pojo.getScore()).isEqualTo(99.5);
    }

    @Test
    @DisplayName("ClassIntrospector caches reflection descriptors for performance")
    void testDescriptorCaching() {
        ClassDescriptor desc1 = ClassIntrospector.describe(SimpleRecord.class);
        ClassDescriptor desc2 = ClassIntrospector.describe(SimpleRecord.class);
        assertThat(desc1).isSameAs(desc2);
    }
}
