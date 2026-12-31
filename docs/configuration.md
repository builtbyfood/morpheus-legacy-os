# Configuration

All settings live on the plugin's settings form: **Administration > Integrations > Plugins > Legacy OS Lab > Settings**.

> **Save every field at once.** Morpheus stores plugin settings as one JSON document and replaces it on every save. If you open the form, change one field and the others are empty in the form, they are cleared. After any save, open the plugin page and check the header and the Setup tab.

## Settings

| Setting | Field | Default | Required |
|---|---|---|---|
| [Appliance URL](#appliance-url) | `applianceUrl` | `https://127.0.0.1` | yes (default works on the appliance) |
| [API credential (Trust ID or name)](#api-credential) | `apiCredential` | empty | yes (or the fallback token) |
| [API token (fallback only)](#api-token-fallback) | `apiToken` | empty | no |
| [Media storage provider ID](#media-storage-provider-id) | `storageProviderId` | empty | no |
| [Media datastore (name or ID)](#media-datastore) | `mediaDatastore` | empty | for NAS listing, NAS import and floppies |
| [Virtual images folder](#virtual-images-folder) | `imageFolder` | empty | for floppies |
| [Advanced: NAS path on hosts](#advanced-host-paths) | `nasHostPath` | empty | no |
| [Advanced: virtual image folder on hosts](#advanced-host-paths) | `imageHostPath` | empty | no |

### Appliance URL

Where the plugin sends its Morpheus REST calls. The plugin runs inside the appliance, so `https://127.0.0.1` reaches the local API without leaving the box. Change it only for an appliance behind a load balancer that does not answer on localhost.

### API credential

A **Trust credential** (Infrastructure > Trust > Credentials), given by numeric ID (preferred) or exact name.

| Credential type | How the plugin uses it |
|---|---|
| API Key | The secret is the bearer token for every call. Replace the credential's secret when the token expires. |
| Username and Password | The plugin requests an OAuth token for that user (password grant, client `morph-api`) and gets a new one when a call returns 401. Use a dedicated service user. |

The user needs to provision instances on the HVM cloud, read and write virtual images and service plans, and create execution requests on HVM hosts (the agent runs the plugin's host scripts as root, so treat this user as an administrator of the hosts).

The secret is read on the appliance through the plugin API when a call is made. It never reaches the browser and is never written to a log.

### API token (fallback)

A pasted API token, used only when **API credential** is empty. Tokens expire (30 days by default), after which every call fails with 401, so prefer a credential.

### Media storage provider ID

The storage provider (Infrastructure > Storage > File Shares) where Morpheus keeps the virtual images the plugin creates. Empty means the Morpheus default. Set it when you want imported legacy media kept on a particular share, typically the same NAS that holds your media datastore, so that floppy images become visible to the hosts.

### Media datastore

The datastore that holds your ISO, floppy and disk images, by name or ID. It must be a datastore of the HVM cluster (Infrastructure > Clusters > cluster > Storage > Data Stores), so that Morpheus mounts it on every host. The plugin finds where it is mounted from the datastore's `externalPath`.

Used by:

- **Media > From your NAS** (lists the files and imports them through a host),
- **Lab VMs > Floppy A:** (together with the virtual images folder),
- **Setup** (shows `ok` when set).

### Virtual images folder

A folder **inside the media datastore** where your media storage provider keeps virtual images, laid out the way Morpheus stores them: `<image id>/<file>`. Example: `template/iso/<appliance-name>/morpheus-virtual-images`.

Why it is needed: Morpheus can attach ISO images as a CD-ROM itself, but it has no floppy drive. To put a raw floppy image into a VM, the helper points the VM's `fda` drive at the image file on the host. The plugin finds that file as `<media datastore mount>/<virtual images folder>/<image id>/<first file>`.

Leave it empty if you never use floppies. A path containing `..` is refused.

### Advanced host paths

`nasHostPath` and `imageHostPath` are an older way to point the plugin at media without a Morpheus datastore: an absolute folder that exists on **every** host (for example a share you mount yourself). They are used only when **Media datastore** is empty. `nasHostPath` replaces the datastore root for NAS listing and import; `imageHostPath` replaces the virtual images folder for floppies.

## Permissions to open the page

The page and every plugin route (`/plugin/legacyOsLab` and `/plugin/legacyOsLab/api/*`) require the Morpheus role permission **admin-cm: Full**. Users without it get an access error. The page calls its routes with the signed-in browser session.

## The "Legacy OS Lab" service plan

Created from the Setup tab, code `legacy-os-lab`:

| Property | Value |
|---|---|
| Provision type | KVM / HVM (the `mvm` instance type's provision type) |
| Memory | custom, 16 MB to 4096 MB |
| Cores | custom, 1 to 2 |
| Disk | custom, 1 to 64 GB, extra volumes allowed |
| Clouds | every cloud that has an HVM cluster at creation time |
| Visibility | public |

Provisioning uses it whenever it exists. Without it the plugin falls back to the `kvm-custom` plan, then to any other custom-size plan, then to the smallest fixed plan that fits. The plan only holds sizes; all legacy hardware comes from the profile.

OpenVMS x86 needs 4 GB or more. If you raise the plan's memory range, edit the plan in Administration > Plans & Pricing.

## Files on each host

| Path | What |
|---|---|
| `/usr/local/sbin/legacy-os-overlayd` | The helper (Python 3) |
| `/etc/systemd/system/legacy-os-overlayd.service` | Its systemd unit |
| `/etc/legacy-os-lab/overlays/<domain-uuid>.json` | One overlay per VM. Written on every host of the VM's cluster so the overlay follows the VM. |
| `/run/legacy-os-lab/<domain-uuid>.json` | Last apply status per VM (what changed, when, how long the define took) |
| `/etc/legacy-os-lab/no-inject` | Not there by default. While it exists, the helper leaves `<vm>.tmp.xml` alone and only re-applies overlays after a define. |
| `/mnt/*/legacy-os-lab/overlays/` | Also searched for overlays, so a shared datastore folder can hold them |

The overlay format is documented in [host-helper.md](host-helper.md#overlay-file-format).
