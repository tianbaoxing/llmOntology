package com.conca.ontology.a2a.dto;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

import io.a2a.spec.AgentCard;
import io.a2a.spec.AgentInterface;
import io.a2a.spec.AgentSkill;
import io.a2a.spec.APIKeySecurityScheme;
import io.a2a.spec.HTTPAuthSecurityScheme;
import io.a2a.spec.MutualTLSSecurityScheme;
import io.a2a.spec.OAuth2SecurityScheme;
import io.a2a.spec.OpenIdConnectSecurityScheme;
import io.a2a.spec.SecurityScheme;

/**
 * 远端智能体的 Agent Card 详情（按地址实时取卡的结果）。
 * 保留页面展示用的字段；签名只透出数量，不透出签名内容。
 */
public record A2aAgentCardDTO(String name, String description, String url, String version,
        String protocolVersion, String preferredTransport, List<String> defaultInputModes,
        List<String> defaultOutputModes, String documentationUrl, String iconUrl, List<Skill> skills,
        Capabilities capabilities, Provider provider, List<Interface> additionalInterfaces,
        boolean supportsAuthenticatedExtendedCard, Map<String, Security> securitySchemes,
        List<String> security, int signatureCount) {

    /** 技能：远端声明的一项能力；security 为该技能要求的方案名（已去重） */
    public record Skill(String id, String name, String description, List<String> tags, List<String> examples,
            List<String> inputModes, List<String> outputModes, List<String> security) {
    }

    /** 能力声明 */
    public record Capabilities(boolean streaming, boolean pushNotifications, boolean stateTransitionHistory) {
    }

    /** 提供方 */
    public record Provider(String organization, String url) {
    }

    /** 主 url 之外的备用接口 */
    public record Interface(String transport, String url) {
    }

    /** 鉴权方案：只保留展示用的字段，不随类型变化的字段为 null */
    public record Security(String type, String description, String name, String in, String scheme,
            String bearerFormat, String openIdConnectUrl, String oauth2MetadataUrl) {
    }

    public static A2aAgentCardDTO of(AgentCard card) {
        List<Skill> skills = card.skills() == null ? List.of()
                : card.skills().stream().map(A2aAgentCardDTO::skill).toList();
        List<Interface> interfaces = card.additionalInterfaces() == null ? List.of()
                : card.additionalInterfaces().stream().map(A2aAgentCardDTO::iface).toList();
        Map<String, Security> schemes = new LinkedHashMap<>();
        if (card.securitySchemes() != null) {
            card.securitySchemes().forEach((k, v) -> schemes.put(k, security(v)));
        }
        return new A2aAgentCardDTO(card.name(), card.description(), card.url(), card.version(),
                card.protocolVersion(), card.preferredTransport(), list(card.defaultInputModes()),
                list(card.defaultOutputModes()), card.documentationUrl(), card.iconUrl(), skills,
                new Capabilities(card.capabilities().streaming(), card.capabilities().pushNotifications(),
                        card.capabilities().stateTransitionHistory()),
                card.provider() == null ? null : new Provider(card.provider().organization(), card.provider().url()),
                interfaces, card.supportsAuthenticatedExtendedCard(), schemes, securityKeys(card.security()),
                card.signatures() == null ? 0 : card.signatures().size());
    }

    private static Skill skill(AgentSkill s) {
        return new Skill(s.id(), s.name(), s.description(), list(s.tags()), list(s.examples()),
                list(s.inputModes()), list(s.outputModes()), securityKeys(s.security()));
    }

    private static Interface iface(AgentInterface i) {
        return new Interface(i.transport(), i.url());
    }

    /** security 为方案组的列表（组内方案须同时满足，组间任选其一），页面只展示涉及的全部方案名 */
    private static List<String> securityKeys(List<Map<String, List<String>>> security) {
        if (security == null) {
            return List.of();
        }
        LinkedHashSet<String> keys = new LinkedHashSet<>();
        security.stream().filter(m -> m != null).forEach(m -> keys.addAll(m.keySet()));
        return new ArrayList<>(keys);
    }

    private static Security security(SecurityScheme s) {
        if (s instanceof APIKeySecurityScheme a) {
            return new Security(a.getType(), a.getDescription(), a.getName(), a.getIn(), null, null, null, null);
        }
        if (s instanceof HTTPAuthSecurityScheme h) {
            return new Security(h.getType(), h.getDescription(), null, null, h.getScheme(), h.getBearerFormat(), null, null);
        }
        if (s instanceof OAuth2SecurityScheme o) {
            return new Security(o.getType(), o.getDescription(), null, null, null, null, null, o.getOauth2MetadataUrl());
        }
        if (s instanceof OpenIdConnectSecurityScheme c) {
            return new Security(c.getType(), c.getDescription(), null, null, null, null, c.getOpenIdConnectUrl(), null);
        }
        return new Security(s instanceof MutualTLSSecurityScheme m ? m.getType() : null, s.getDescription(), null, null, null, null, null, null);
    }

    private static List<String> list(List<String> values) {
        return values == null ? List.of() : List.copyOf(values);
    }
}
