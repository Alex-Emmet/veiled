# Migrate destination approaches

Open a draft of each map that has authored navigation. Keep the existing seat
positions. Gameplay still uses them for seat assignment and local guidance.
The editor carries a uniquely matched legacy binding forward when you move
its destination.

1. Open **Destination approaches** in the map editor. Record the approved
   points on each legacy seat binding listed as a missing destination.
2. Choose the meeting area and approve the entrance points you want players
   to use. If older seats used different entrance policies, choose the points
   that should serve the whole meeting. The game switches to the assigned seat
   marker after the player enters the meeting area.
3. Select each obsolete seat binding and choose **Reset to automatic** to
   remove it. For another unresolved binding, identify the right object,
   approve its points on that object's entry and remove the unresolved entry.
4. Review the map's validation results and publish it to compile new
   navigation. Run through meeting arrival and verify that the route ends at
   the area and the seat marker appears inside. If a seat is flagged as outside
   the area or on the wrong floor, repair the seat or meeting geometry before
   publishing.

Publishing turns the approved points of the old seat bindings into meeting
approaches.

An automatic destination can be entered from any side. To limit which entrances
guidance prefers, approve the intended points explicitly. [Direction maps](navigation-directions.md)
