package com.conca.ontology.a2a.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

import com.conca.ontology.a2a.discovery.DiscoveryProperties;

/**
 * A2A 远端智能体发现的配置绑定。名单来源插件与名单目录均为 @Component，由主包扫描装配。
 */
@Configuration
@EnableConfigurationProperties({A2aProperties.class, DiscoveryProperties.class})
public class A2aConfig {
}
