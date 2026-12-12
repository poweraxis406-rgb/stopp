package fr.amethyste.commands;

import com.destroystokyo.paper.event.brigadier.AsyncPlayerSendCommandsEvent;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scoreboard.Team;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class AmethysteCommands extends JavaPlugin implements Listener {

    // permission -> commandes autorisées (minuscules, sans slash)
    private final Map<String, Set<String>> commandesParPermission = new HashMap<>();
    // team -> permissions directes
    private final Map<String, Set<String>> permissionsParTeam = new HashMap<>();
    // team -> teams héritées
    private final Map<String, Set<String>> heritages = new HashMap<>();
    private final Set<String> commandesLibres = new HashSet<>();
    private boolean opIgnore = true;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        chargerConfig();
        getServer().getPluginManager().registerEvents(this, this);
        getLogger().info("AmethysteCommands active.");
    }

    // ---------------------------------------------------------------
    // Configuration
    // ---------------------------------------------------------------

    private void chargerConfig() {
        reloadConfig();
        commandesParPermission.clear();
        permissionsParTeam.clear();
        heritages.clear();
        commandesLibres.clear();

        opIgnore = getConfig().getBoolean("op-ignore-whitelist", true);

        for (String c : getConfig().getStringList("commandes-libres")) {
            commandesLibres.add(normaliser(c));
        }

        ConfigurationSection cmds = getConfig().getConfigurationSection("commandes");
        if (cmds != null) {
            for (String perm : cmds.getKeys(false)) {
                Set<String> liste = new HashSet<>();
                for (String c : cmds.getStringList(perm)) {
                    liste.add(normaliser(c));
                }
                commandesParPermission.put(perm, liste);
            }
        }

        ConfigurationSection groupes = getConfig().getConfigurationSection("groupes");
        if (groupes != null) {
            for (String team : groupes.getKeys(false)) {
                ConfigurationSection g = groupes.getConfigurationSection(team);
                if (g == null) continue;
                permissionsParTeam.put(team, new HashSet<>(g.getStringList("permissions")));
                heritages.put(team, new HashSet<>(g.getStringList("inherits")));
            }
        }
    }

    private String normaliser(String commande) {
        String c = commande.trim().toLowerCase(Locale.ROOT);
        if (c.startsWith("/")) c = c.substring(1);
        return c;
    }

    private String message(String cle) {
        String brut = getConfig().getString("messages." + cle, "");
        return ChatColor.translateAlternateColorCodes('&', brut);
    }

    // ---------------------------------------------------------------
    // Résolution des permissions
    // ---------------------------------------------------------------

    /** Nom de la team du joueur, lu à chaque appel (jamais mis en cache). */
    private String teamDe(Player joueur) {
        Team team = Bukkit.getScoreboardManager().getMainScoreboard()
                .getEntryTeam(joueur.getName());
        return team == null ? null : team.getName();
    }

    /** Ajoute les permissions d'une team et de ses parents, sans boucle infinie. */
    private void collecter(String team, Set<String> resultat, Set<String> visitees) {
        if (team == null || !visitees.add(team)) return;
        Set<String> directes = permissionsParTeam.get(team);
        if (directes != null) resultat.addAll(directes);
        Set<String> parents = heritages.get(team);
        if (parents != null) {
            for (String parent : parents) {
                collecter(parent, resultat, visitees);
            }
        }
    }

    /** Toutes les permissions du plugin pour ce joueur. */
    public Set<String> permissionsDe(Player joueur) {
        Set<String> resultat = new HashSet<>();
        Set<String> visitees = new HashSet<>();
        collecter("everyone", resultat, visitees);
        collecter(teamDe(joueur), resultat, visitees);
        return resultat;
    }

    /** Le joueur a-t-il une permission du plugin ? Accepte aussi les vraies permissions Bukkit. */
    public boolean aPermission(Player joueur, String permission) {
        if (joueur.isOp() && opIgnore) return true;
        if (permissionsDe(joueur).contains(permission)) return true;
        return joueur.hasPermission(permission);
    }

    private boolean estExempte(Player joueur) {
        if (joueur.hasPermission("amethystecommands.bypass")) return true;
        return joueur.isOp() && opIgnore;
    }

    /** La commande (sans slash, sans arguments) est-elle autorisée pour ce joueur ? */
    private boolean commandeAutorisee(Player joueur, String label) {
        if (estExempte(joueur)) return true;

        String commande = label;
        int deuxPoints = commande.indexOf(':');
        if (deuxPoints >= 0) commande = commande.substring(deuxPoints + 1);
        commande = normaliser(commande);

        if (commandesLibres.contains(commande)) return true;

        for (String perm : permissionsDe(joueur)) {
            Set<String> liste = commandesParPermission.get(perm);
            if (liste == null) continue;
            if (liste.contains("*") || liste.contains(commande)) return true;
        }
        return false;
    }

    // ---------------------------------------------------------------
    // Blocage : commande tapée
    // ---------------------------------------------------------------

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void surCommande(PlayerCommandPreprocessEvent event) {
        Player joueur = event.getPlayer();
        String texte = event.getMessage();
        if (texte.length() < 2) return;

        String label = texte.substring(1).split(" ", 2)[0];
        if (!commandeAutorisee(joueur, label)) {
            event.setCancelled(true);
            joueur.sendMessage(message("commande-bloquee"));
        }
    }

    // ---------------------------------------------------------------
    // Blocage : commandes visibles dans l'auto-complétion
    // ---------------------------------------------------------------

    @EventHandler(priority = EventPriority.HIGH)
    public void surEnvoiCommandes(AsyncPlayerSendCommandsEvent<?> event) {
        Player joueur = event.getPlayer();
        if (estExempte(joueur)) return;

        event.getCommandNode().getChildren().removeIf(noeud ->
                !commandeAutorisee(joueur, noeud.getName()));
    }

    // ---------------------------------------------------------------
    // Commande /acmd
    // ---------------------------------------------------------------

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission("amethystecommands.admin")) {
            sender.sendMessage(message("aucune-permission"));
            return true;
        }
        if (args.length == 0) {
            sender.sendMessage(ChatColor.YELLOW + "/acmd reload | /acmd info [joueur]");
            return true;
        }
        if (args[0].equalsIgnoreCase("reload")) {
            chargerConfig();
            for (Player p : Bukkit.getOnlinePlayers()) {
                p.updateCommands();
            }
            sender.sendMessage(message("rechargement"));
            return true;
        }
        if (args[0].equalsIgnoreCase("info")) {
            Player cible = null;
            if (args.length >= 2) {
                cible = Bukkit.getPlayerExact(args[1]);
            } else if (sender instanceof Player p) {
                cible = p;
            }
            if (cible == null) {
                sender.sendMessage(ChatColor.RED + "Joueur introuvable.");
                return true;
            }
            String team = teamDe(cible);
            List<String> perms = new ArrayList<>(permissionsDe(cible));
            sender.sendMessage(ChatColor.GOLD + cible.getName()
                    + ChatColor.GRAY + " | team : " + ChatColor.WHITE + (team == null ? "aucune" : team));
            sender.sendMessage(ChatColor.GRAY + "Permissions : " + ChatColor.WHITE + perms);
            return true;
        }
        sender.sendMessage(ChatColor.YELLOW + "/acmd reload | /acmd info [joueur]");
        return true;
    }
}
