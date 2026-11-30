# Opencode Server on Phone

The domain of running an OpenCode server on the user's Android phone and controlling it from that same phone.

## Language

**Phone server**:
The OpenCode server process that runs on the phone and accepts client connections over the tailnet and the local network.
_Avoid_: hosted server, remote server, backend

**Control app**:
The graphical Android application on the phone that starts, stops and updates the Phone server.
_Avoid_: wrapper, launcher, dashboard, GUI shell

**Client**:
An OpenCode application that connects to the Phone server: the official app on the phone itself or an OpenCode application on another computer.
_Avoid_: consumer, frontend, peer

**Server store**:
The directory on the phone that holds the Phone server's configuration and session data, kept separate from the data of the server on alex-pc.
_Avoid_: workspace, profile, home
