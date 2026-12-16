package net.goldtreeservers.worldguardextraflags.listeners;

import com.destroystokyo.paper.event.entity.PhantomPreSpawnEvent;
import com.destroystokyo.paper.event.entity.PlayerNaturallySpawnCreaturesEvent;
import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldguard.LocalPlayer;
import com.sk89q.worldguard.bukkit.WorldGuardPlugin;
import com.sk89q.worldguard.protection.ApplicableRegionSet;
import com.sk89q.worldguard.protection.flags.Flags;
import com.sk89q.worldguard.protection.flags.StateFlag.State;
import com.sk89q.worldguard.protection.regions.RegionContainer;
import com.sk89q.worldguard.session.SessionManager;
import io.papermc.paper.event.entity.ElderGuardianAppearanceEvent;
import lombok.RequiredArgsConstructor;
import org.bukkit.Bukkit;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockReceiveGameEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason;
import org.bukkit.event.entity.EntityTargetLivingEntityEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.raid.RaidTriggerEvent;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;

import java.util.Collection;

/**
 * A player with both "interact: deny" and "invincible: allow" where he stands is a viewer: he runs
 * around in survival, but mobs and the world do not react to him. "interact: deny" alone is not
 * enough: protected regions set it for everyone, and their members must still fight mobs.
 */
@RequiredArgsConstructor
public class ViewerListener implements Listener
{
	// Scoreboard tag and team. The tag is saved together with the invulnerability,
	// so after a server crash we still know that the invulnerability is ours to remove.
	private static final String VIEWER = "wgef_viewer";

	private final WorldGuardPlugin worldGuardPlugin;
	private final RegionContainer regionContainer;
	private final SessionManager sessionManager;

	public void update(Player player)
	{
		boolean marked = ViewerListener.isViewer(player);
		if (!this.isViewerRegion(player))
		{
			this.release(player);
		}
		else if (!marked || player.getAffectsSpawning()) // affectsSpawning is not saved: true again after a crash or respawn
		{
			this.apply(player, true);
		}
	}

	public void release(Player player)
	{
		if (ViewerListener.isViewer(player))
		{
			this.apply(player, false);
		}
	}

	private void apply(Player player, boolean viewer)
	{
		if (viewer)
		{
			player.addScoreboardTag(ViewerListener.VIEWER);
		}
		else
		{
			player.removeScoreboardTag(ViewerListener.VIEWER);
		}

		player.setInvulnerable(viewer); // vanilla mobs do not see such a player as an enemy and drop him as a target
		player.setAffectsSpawning(!viewer);
		player.setCollidable(!viewer);
		player.setSleepingIgnored(viewer);

		// Pushing players is calculated by the client, which knows only the team rule
		Scoreboard scoreboard = Bukkit.getScoreboardManager().getMainScoreboard();
		Team team = scoreboard.getTeam(ViewerListener.VIEWER);
		if (team == null)
		{
			team = scoreboard.registerNewTeam(ViewerListener.VIEWER);
			team.setOption(Team.Option.COLLISION_RULE, Team.OptionStatus.NEVER);
		}

		if (!viewer)
		{
			team.removeEntry(player.getName());
		}
		else if (scoreboard.getEntryTeam(player.getName()) == null) // do not take him out of someone else's team
		{
			team.addEntry(player.getName());
		}
	}

	private boolean isViewerRegion(Player player)
	{
		LocalPlayer localPlayer = this.worldGuardPlugin.wrapPlayer(player);
		return !this.sessionManager.hasBypass(localPlayer, localPlayer.getWorld())
				&& ViewerListener.isViewerRegion(this.regionContainer.createQuery().getApplicableRegions(BukkitAdapter.adapt(player.getLocation())), localPlayer);
	}

	static boolean isViewerRegion(ApplicableRegionSet regions, LocalPlayer localPlayer)
	{
		return regions.queryState(localPlayer, Flags.INTERACT) == State.DENY
				&& regions.queryState(localPlayer, Flags.INVINCIBILITY) == State.ALLOW;
	}

	private static boolean isViewer(Entity entity)
	{
		return entity instanceof Player && entity.getScoreboardTags().contains(ViewerListener.VIEWER);
	}

	@EventHandler
	public void onPlayerJoinEvent(PlayerJoinEvent event)
	{
		this.update(event.getPlayer());
	}

	@EventHandler
	public void onPlayerQuitEvent(PlayerQuitEvent event)
	{
		this.release(event.getPlayer());
	}

	// Also food in the hand and experience orbs
	@EventHandler(ignoreCancelled = true)
	public void onEntityTargetLivingEntityEvent(EntityTargetLivingEntityEvent event)
	{
		if (ViewerListener.isViewer(event.getTarget()))
		{
			event.setCancelled(true);
		}
	}

	// Sculk sensors, shriekers, wardens
	@EventHandler(ignoreCancelled = true)
	public void onBlockReceiveGameEvent(BlockReceiveGameEvent event)
	{
		Entity entity = event.getEntity();
		if (ViewerListener.isViewer(entity)
				|| entity instanceof Projectile projectile && projectile.getShooter() instanceof Player shooter && ViewerListener.isViewer(shooter))
		{
			event.setCancelled(true);
		}
	}

	// setAffectsSpawning covers spawners, trial spawners and despawning, but not the spawns below

	@EventHandler(ignoreCancelled = true)
	public void onPlayerNaturallySpawnCreaturesEvent(PlayerNaturallySpawnCreaturesEvent event)
	{
		if (ViewerListener.isViewer(event.getPlayer()))
		{
			event.setCancelled(true);
		}
	}

	@EventHandler(ignoreCancelled = true)
	public void onPhantomPreSpawnEvent(PhantomPreSpawnEvent event)
	{
		if (ViewerListener.isViewer(event.getSpawningEntity()))
		{
			event.setCancelled(true);
			event.setShouldAbortSpawn(true);
		}
	}

	// Pillager patrols and zombie sieges appear near a random player, the event does not say which one
	@EventHandler(ignoreCancelled = true, priority = EventPriority.LOW)
	public void onCreatureSpawnEvent(CreatureSpawnEvent event)
	{
		if (event.getSpawnReason() != SpawnReason.PATROL && event.getSpawnReason() != SpawnReason.VILLAGE_INVASION)
		{
			return;
		}

		Collection<Player> players = event.getLocation().getNearbyPlayers(128);
		if (!players.isEmpty() && players.stream().allMatch(ViewerListener::isViewer))
		{
			event.setCancelled(true);
		}
	}

	@EventHandler(ignoreCancelled = true)
	public void onRaidTriggerEvent(RaidTriggerEvent event)
	{
		if (ViewerListener.isViewer(event.getPlayer()))
		{
			event.setCancelled(true);
		}
	}

	@EventHandler(ignoreCancelled = true)
	public void onElderGuardianAppearanceEvent(ElderGuardianAppearanceEvent event)
	{
		if (ViewerListener.isViewer(event.getAffectedPlayer()))
		{
			event.setCancelled(true);
		}
	}
}
