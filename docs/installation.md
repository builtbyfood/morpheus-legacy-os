# Installation

This guide takes you from nothing to a first legacy VM. Allow about 20 minutes, most of it waiting for Morpheus.

- [1. Check the prerequisites](#1-check-the-prerequisites)
- [2. Get the plugin jar](#2-get-the-plugin-jar)
- [3. Upload the plugin to Morpheus](#3-upload-the-plugin-to-morpheus)
- [4. Create the API credential](#4-create-the-api-credential)
- [5. Add your media share as a datastore](#5-add-your-media-share-as-a-datastore)
- [6. Fill in the plugin settings](#6-fill-in-the-plugin-settings)
- [7. Run the Setup tab](#7-run-the-setup-tab)
- [8. Install the host helper](#8-install-the-host-helper)
- [9. Import media and provision a first VM](#9-import-media-and-provision-a-first-vm)
- [Upgrading](#upgrading)
- [Uninstalling](#uninstalling)

## 1. Check the prerequisites

| Item | Requirement | How to check |
|---|---|---|
| Morpheus | 9.1.2 (tested 9.1.2.1). The plugin declares 9.0.0 as its minimum. | Footer of the Morpheus UI, or `GET /api/appliance-settings` |
| HVM cluster | At least one HVM (MVM) cluster with its hosts in Morpheus | Infrastructure > Clusters |
| Host OS | Linux with systemd, QEMU and libvirt (tested Ubuntu 26.04, QEMU 10.2.1, libvirt 12.0.0) | `virsh version` on a host |
| Python on hosts | `python3` and the libvirt bindings (`python3-libvirt` on Ubuntu and Debian) | `python3 -c 'import libvirt'` |
| Morpheus agent | Running on every HVM host. The plugin does all host work through agent execution requests. | Host page in Morpheus shows the agent as connected |
| Service user | A Morpheus user that can provision instances on the HVM cloud and read clusters, servers, networks, plans and virtual images | Administration > Users |

Install the Python bindings on each host if they are missing. Do it with your normal configuration management, or from a Morpheus task that runs on the host:

```bash
apt-get install -y python3-libvirt
```

## 2. Get the plugin jar

Either download `legacy-os-lab-<version>-all.jar` from this repository's Releases page, or build it:

```bash
cd plugin
./gradlew shadowJar        # Windows: gradlew.bat shadowJar
# output: plugin/build/libs/legacy-os-lab-<version>-all.jar
```

Build with **JDK 17**. The Groovy 3 compiler used by the Morpheus plugin toolchain fails on JDK 21. See [building.md](building.md) for details.

## 3. Upload the plugin to Morpheus

1. Go to **Administration > Integrations > Plugins**.
2. Press **Add** and choose the `-all.jar` file.
3. The plugin appears as **Legacy OS Lab** (code `legacyOsLab`).

The plugin page is at `https://<your-appliance>/plugin/legacyOsLab`. It needs a signed-in browser session: Morpheus plugin routes redirect API-token requests to the sign-in page.

## 4. Create the API credential

The plugin calls your appliance's own REST API to provision instances, read clusters and run agent execution requests on hosts. It needs an identity for that.

1. Create (or pick) a Morpheus user for the plugin, for example `legacy-os-lab`, with rights to provision on the HVM cloud.
2. Go to **Infrastructure > Trust > Credentials > Add** and create one of:
   - **API Key** credential holding an API token of that user. The plugin uses the secret as its bearer token.
   - **Username and Password** credential for that user. The plugin requests its own OAuth token (client `morph-api`) and refreshes it when it expires. This is the most hands-off option.
3. Note the credential's **numeric ID** (shown in the credential list or its URL). The ID is preferred over the name.

The plugin reads the secret on the appliance through the plugin API at run time. The secret is never sent to the browser and is never logged.

## 5. Add your media share as a datastore

Your ISO and floppy images live on a NAS. The plugin lists and imports them through a host, so the share must be mounted on the HVM hosts. Let Morpheus do that:

1. Go to **Infrastructure > Clusters > (your HVM cluster) > Storage > Data Stores > Add**.
2. Add the share as **NFS**. Read-only is fine for media.
3. Wait until the datastore shows as online. Morpheus mounts it on every host of the cluster.

If your Morpheus **virtual images** are stored on a file-share storage provider that lives inside that same NAS share, note the folder inside the share where Morpheus keeps them as `<image id>/<file>`. The plugin needs that folder to attach floppy images (see [configuration.md](configuration.md#virtual-images-folder)).

> No NAS? You can still import media from a URL and provision from ISOs. Floppy disks need the virtual images folder to be visible on the hosts.

## 6. Fill in the plugin settings

Open **Administration > Integrations > Plugins > Legacy OS Lab > Settings** (the pencil icon) and fill in:

| Setting | Typical value |
|---|---|
| Appliance URL | `https://127.0.0.1` (leave the default when the plugin runs on the appliance it manages) |
| API credential | The credential's numeric ID from step 4 |
| Media storage provider ID | The storage provider that holds your virtual images (Infrastructure > Storage > File Shares), or empty for the Morpheus default |
| Media datastore | The datastore name or ID from step 5 |
| Virtual images folder | The folder inside that datastore where virtual images are kept, for example `template/iso/morpheus-virtual-images` |

**Fill every field you use in a single save.** Morpheus replaces the whole plugin configuration on each save, so a save with one field empty clears it. Every setting is described in [configuration.md](configuration.md).

Open the plugin page. The header should read **Morpheus API: connected as `<user>`**. If it shows "no credential set" or "not connected", see [troubleshooting](troubleshooting.md#the-header-says-not-connected).

## 7. Run the Setup tab

Open the **Setup** tab and press **Check**. It shows three items:

![Setup tab](images/tab-setup.png)

| Item | What to do |
|---|---|
| Media datastore | Shows `ok` with the datastore name when the setting is filled in. |
| Host helper on every HVM host | Opens the Host Helper tab (next step). |
| "Legacy OS Lab" service plan | Press **Create Legacy OS Lab plan**. It creates a KVM service plan with custom sizes from 16 MB to 4 GB RAM, 1 to 2 cores and 1 to 64 GB disk, and links it to every HVM cloud. Normal plans start too big for DOS-era guests. |

Setup only adds Legacy OS Lab objects. It never changes existing plans, clouds or hosts.

## 8. Install the host helper

Open **Host Helper** and press **Install / update on every HVM host**.

![Host Helper tab](images/tab-host-helper.png)

For each host the plugin sends one agent execution request that:

1. checks for `python3` and the `libvirt` module,
2. writes `/usr/local/sbin/legacy-os-overlayd` (the copy bundled in the jar) and byte-compiles it,
3. writes and enables the systemd unit `legacy-os-overlayd.service`,
4. restarts it and reports `active` and the helper version.

Press **Check hosts** afterwards. Every host should show the bundled helper version, service `active`, and its overlay count. Details and manual commands: [host-helper.md](host-helper.md).

## 9. Import media and provision a first VM

FreeDOS is a good first test: it is free and small.

1. Download the FreeDOS 1.4 **Legacy CD** (`FD14LGCY.iso`) from <https://www.freedos.org/download/> and put it on your NAS share.
2. **Media > From your NAS**: pick a host, press **List files**, find the ISO, give it an image name and OS type, press **Import**. Watch **Imports in progress** until the image is `Active`.
3. **Catalog**: find **FreeDOS 1.2 to 1.4** and press **Provision**.
4. **Provision**: enter a name, choose the cluster, host and network, pick the FreeDOS image as boot media and press **Provision**. The log below the button shows each step: instance created, stopped, overlay applied, started.
5. Open the instance in Morpheus and launch its **Console**. The FreeDOS installer is waiting.

Next: read [using-the-plugin.md](using-the-plugin.md) for every tab, and [profiles.md](profiles.md) for the recipe of the OS you want.

## Upgrading

1. Upload the new jar under **Administration > Integrations > Plugins** (Morpheus replaces the old version; settings are kept).
2. Open **Host Helper** and compare each host's helper version with the bundled version in the page header. Press **Install / update on every HVM host** when they differ. Running VMs are not touched; existing overlays stay in place.
3. Read [CHANGELOG.md](../CHANGELOG.md) for profile changes. Existing VMs keep the overlay they were provisioned with; use **Lab VMs > Re-apply** after editing an overlay by hand if you want a VM to pick up a new profile value.

## Uninstalling

1. Remove the overlays you no longer want (**Lab VMs > Remove overlay**). A VM without an overlay keeps its current libvirt definition until Morpheus next rebuilds it, then reverts to plain Morpheus hardware.
2. On each host, stop and remove the helper (from a Morpheus task or the console):

   ```bash
   systemctl disable --now legacy-os-overlayd
   rm -f /etc/systemd/system/legacy-os-overlayd.service /usr/local/sbin/legacy-os-overlayd
   systemctl daemon-reload
   # optional: rm -rf /etc/legacy-os-lab /run/legacy-os-lab
   ```

3. Delete the plugin under **Administration > Integrations > Plugins**.
4. Optionally delete the **Legacy OS Lab** service plan once no instance uses it.
