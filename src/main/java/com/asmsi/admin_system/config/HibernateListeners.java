package com.asmsi.admin_system.config;

import com.asmsi.admin_system.admin.AuditListener;
import com.asmsi.admin_system.service.RosterCache;
import java.util.List;
import org.hibernate.boot.Metadata;
import org.hibernate.boot.spi.BootstrapContext;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.event.service.spi.EventListenerRegistry;
import org.hibernate.event.spi.EventType;
import org.hibernate.integrator.spi.Integrator;
import org.hibernate.jpa.boot.spi.IntegratorProvider;
import org.hibernate.service.spi.SessionFactoryServiceRegistry;
import org.springframework.boot.autoconfigure.orm.jpa.HibernatePropertiesCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Hooks the audit trail and the roster cache into Hibernate while it is being built, so they see every save from
 * the very first one.
 *
 * Hibernate is built in the background (spring.data.jpa.repositories.bootstrap-mode=deferred), so the web server
 * opens its port without waiting for it: on a small server, building it for all the tables takes minutes, longer
 * than the host waits for the port. Nothing here may wait for Hibernate itself.
 */
@Configuration
public class HibernateListeners {

    @Bean
    HibernatePropertiesCustomizer auditAndRosterHook(AuditListener audit, RosterCache roster) {
        Integrator hook = new Integrator() {
            @Override
            public void integrate(Metadata metadata, BootstrapContext context, SessionFactoryImplementor factory) {
                EventListenerRegistry r = factory.getServiceRegistry().getService(EventListenerRegistry.class);
                for (Object l : List.of(audit, roster)) {
                    r.appendListeners(EventType.POST_INSERT, (org.hibernate.event.spi.PostInsertEventListener) l);
                    r.appendListeners(EventType.POST_UPDATE, (org.hibernate.event.spi.PostUpdateEventListener) l);
                    r.appendListeners(EventType.POST_DELETE, (org.hibernate.event.spi.PostDeleteEventListener) l);
                }
            }

            @Override
            public void disintegrate(SessionFactoryImplementor factory, SessionFactoryServiceRegistry registry) { }
        };
        return props -> props.put("hibernate.integrator_provider", (IntegratorProvider) () -> List.of(hook));
    }
}
