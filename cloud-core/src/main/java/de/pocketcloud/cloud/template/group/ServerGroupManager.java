package de.pocketcloud.cloud.template.group;

import de.pocketcloud.api.CloudAPI;
import de.pocketcloud.api.component.builder.IServerGroupBuilder;
import de.pocketcloud.api.component.group.IServerGroup;
import de.pocketcloud.api.component.template.ITemplate;
import de.pocketcloud.api.provider.write.IWriteServerGroupProvider;
import de.pocketcloud.api.search.ServerGroupSearchQuery;
import de.pocketcloud.cloud.PocketCloud;
import de.pocketcloud.cloud.builder.ServerGroupBuilder;
import de.pocketcloud.cloud.cluster.data.ClusterDataModule;
import de.pocketcloud.cloud.console.log.CloudLogger;
import de.pocketcloud.cloud.event.impl.group.ServerGroupAddTemplateEvent;
import de.pocketcloud.cloud.event.impl.group.ServerGroupCreateEvent;
import de.pocketcloud.cloud.event.impl.group.ServerGroupRemoveEvent;
import de.pocketcloud.cloud.event.impl.group.ServerGroupRemoveTemplateEvent;
import de.pocketcloud.cloud.provider.CloudProvider;
import de.pocketcloud.cloud.template.Template;
import de.pocketcloud.cloud.util.benchmark.Benchmark;
import de.pocketcloud.cloud.util.benchmark.BenchmarkTiming;
import de.pocketcloud.common.lifecycle.Loadable;
import de.pocketcloud.common.util.NumberUtils;
import de.pocketcloud.shared.event.group.ServerGroupCreatedEvent;
import de.pocketcloud.shared.event.group.ServerGroupDeletedEvent;
import de.pocketcloud.shared.event.group.ServerGroupUpdatedEvent;
import lombok.Getter;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

public final class ServerGroupManager implements Loadable, IWriteServerGroupProvider {

    @Getter
    private boolean loaded = false;
    private final Map<String, ServerGroup> serverGroups = new ConcurrentHashMap<>();

    @Override
    public void load() {
        CloudLogger.get().info("Loading server groups...");
        CloudProvider.current().getServerGroups().thenSuccess(serverGroups::putAll)
                .thenSuccess(_ -> loaded = true);
    }

    @Override
    public void unload() {
        loaded = false;
        CloudLogger.get().info("Unloading server groups...");
        serverGroups.clear();
    }

    @Override
    public void create(IServerGroupBuilder builder) {
        ServerGroup serverGroup = (ServerGroup) builder.build();
        if (!checkName(serverGroup.name())) throw new IllegalArgumentException("ServerGroup name must only contain letters, numbers, underscores and hyphens");
        if (ClusterDataModule.forwardGroupCreate(serverGroup)) return;
        createGroup(serverGroup);
    }

    /** Creates the group on this node; in a cluster only called on the head. */
    public void createGroup(ServerGroup serverGroup) {
        if (!checkName(serverGroup.name())) throw new IllegalArgumentException("ServerGroup name must only contain letters, numbers, underscores and hyphens");
        Benchmark.startTiming("server_group_creation");
        try {
            ServerGroupCreateEvent ev = new ServerGroupCreateEvent(serverGroup);
            ev.call();
            if (ev.isCancelled()) {
                Benchmark.stopTiming("server_group_creation");
                return;
            }

            CloudProvider.current().addServerGroup(serverGroup);
            PocketCloud.instance().cluster().templateStorage().createGroup(serverGroup.name());
            add(serverGroup);
            BenchmarkTiming res = Benchmark.stopTiming("server_group_creation");
            CloudLogger.get().success("Successfully §acreated §rthe server group §b{}§r. §8(§rTook §b{}ms§8)", serverGroup.name(), NumberUtils.formatNumber(res.duration(), 2));
            serverGroup.syncOut();
            CloudAPI.instance().events().call(new ServerGroupCreatedEvent(serverGroup));
        } catch (IOException e) {
            CloudLogger.get().exception("Failed to create server group {}", e, serverGroup.name());
            Benchmark.stopTiming("server_group_creation");
            serverGroups.remove(serverGroup.name());
        }
    }

    @Override
    public void add(IServerGroup serverGroup) {
        serverGroups.put(serverGroup.name(), requireServerGroup(serverGroup));
    }

    @Override
    public void addTemplate(IServerGroup group, ITemplate template) {
        ServerGroup serverGroup = requireServerGroup(group);
        if (ClusterDataModule.forwardGroupTemplate(serverGroup, template, true)) return;
        Benchmark.startTiming("server_group_add_template");
        ServerGroupAddTemplateEvent ev = new ServerGroupAddTemplateEvent(serverGroup, (Template) template);
        ev.call();
        if (ev.isCancelled()) {
            Benchmark.stopTiming("server_group_add_template");
            return;
        }

        if (group.is(template)) {
            CloudLogger.get().warn("Template §b{} §ris already part of group §b{}§r.", template.name(), serverGroup.name());
            Benchmark.stopTiming("server_group_add_template");
            return;
        }

        Collection<String> oldTemplates = new ArrayList<>(serverGroup.templates());
        Collection<String> templates = new ArrayList<>(serverGroup.templates());
        templates.add(template.name());
        serverGroup.templates(templates);

        CloudProvider.current().editServerGroup(serverGroup, serverGroup.write());
        BenchmarkTiming res = Benchmark.stopTiming("server_group_add_template");
        CloudLogger.get().success("Successfully §aadded §b{} §rto the server group §b{}§r. §8(§rTook §b{}ms§8)", template.name(), serverGroup.name(), NumberUtils.formatNumber(res.duration(), 2));
        serverGroup.syncOut();
        CloudAPI.instance().events().call(new ServerGroupUpdatedEvent(serverGroup, oldTemplates, serverGroup.templates()));
    }

    @Override
    public void removeTemplate(IServerGroup group, ITemplate template) {
        ServerGroup serverGroup = requireServerGroup(group);
        if (!checkName(template.name())) throw new IllegalArgumentException("ServerGroup name must only contain letters, numbers, underscores and hyphens");
        if (ClusterDataModule.forwardGroupTemplate(serverGroup, template, false)) return;
        Benchmark.startTiming("server_group_remove_template");
        ServerGroupRemoveTemplateEvent ev = new ServerGroupRemoveTemplateEvent(serverGroup, (Template) template);
        ev.call();
        if (ev.isCancelled()) {
            Benchmark.stopTiming("server_group_remove_template");
            return;
        }

        if (!group.is(template)) {
            CloudLogger.get().warn("Template §b{} §ris not part of group §b{}§r.", template.name(), serverGroup.name());
            Benchmark.stopTiming("server_group_remove_template");
            return;
        }

        Collection<String> oldTemplates = new ArrayList<>(serverGroup.templates());
        Collection<String> templates = new ArrayList<>(serverGroup.templates());
        templates.remove(template.name());
        serverGroup.templates(templates);

        CloudProvider.current().editServerGroup(serverGroup, serverGroup.write());
        BenchmarkTiming res = Benchmark.stopTiming("server_group_remove_template");
        CloudLogger.get().success("Successfully §cremoved §b{} §rfrom the server group §b{}§r. §8(§rTook §b{}ms§8)", template.name(), serverGroup.name(), NumberUtils.formatNumber(res.duration(), 2));
        serverGroup.syncOut();
        CloudAPI.instance().events().call(new ServerGroupUpdatedEvent(serverGroup, oldTemplates, serverGroup.templates()));
    }

    @Override
    public void remove(IServerGroup serverGroup) {
        serverGroups.remove(serverGroup.name());
    }

    @Override
    public void delete(IServerGroup group) {
        ServerGroup serverGroup = requireServerGroup(group);
        if (ClusterDataModule.forwardGroupDelete(serverGroup)) return;
        Benchmark.startTiming("server_group_removal");
        ServerGroupRemoveEvent ev = new ServerGroupRemoveEvent(serverGroup);
        ev.call();
        if (ev.isCancelled()) {
            Benchmark.stopTiming("server_group_removal");
            return;
        }

        CloudProvider.current().removeServerGroup(serverGroup);
        try {
            PocketCloud.instance().cluster().templateStorage().deleteGroup(serverGroup.name());
        } catch (Exception e) {
            CloudLogger.get().exception("Failed to remove server group directory of {}", e, serverGroup.name());
        }

        remove(serverGroup);
        BenchmarkTiming res = Benchmark.stopTiming("server_group_removal");
        CloudLogger.get().success("Successfully §cremoved §rthe server group §b{}§r. §8(§rTook §b{}ms§8)", serverGroup.name(), NumberUtils.formatNumber(res.duration(), 2));
        serverGroup.markForRemoval().syncOut();
        CloudAPI.instance().events().call(new ServerGroupDeletedEvent(serverGroup));
    }

    @Override
    public IServerGroupBuilder builder() {
        return new ServerGroupBuilder();
    }

    @Override
    public boolean check(String name) {
        return serverGroups.containsKey(name);
    }

    public boolean checkName(String name) {
        return !name.contains("..") && !name.contains("/") && !name.contains("\\") && !name.contains(".")
                && !name.contains(":") && !name.startsWith("-") && name.matches("[a-zA-Z0-9_\\-]+");
    }

    public Optional<IServerGroup> get(String name) {
        return Optional.ofNullable(serverGroups.get(name));
    }

    @Override
    public Collection<IServerGroup> query(ServerGroupSearchQuery searchQuery) {
        return widen(serverGroups.values().stream()
                .filter(searchQuery::matches)
                .toList());
    }

    @Override
    public Collection<IServerGroup> query(Consumer<ServerGroupSearchQuery> queryConsumer) {
        ServerGroupSearchQuery searchQuery = new ServerGroupSearchQuery();
        queryConsumer.accept(searchQuery);
        return query(searchQuery);
    }

    @Override
    public int groupsCount() {
        return serverGroups.size();
    }

    public Collection<IServerGroup> getAll() {
        return widen(List.copyOf(serverGroups.values()));
    }

    @SuppressWarnings("unchecked")
    private <T extends IServerGroup> Collection<IServerGroup> widen(Collection<T> collection) {
        return (Collection<IServerGroup>) collection;
    }

    private ServerGroup requireServerGroup(IServerGroup group) {
        if (!(group instanceof ServerGroup serverGroup)) {
            throw new IllegalArgumentException("Unsupported ICloudServer implementation: " + group.getClass().getName());
        }

        return serverGroup;
    }
}