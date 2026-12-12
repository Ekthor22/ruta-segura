package cl.ekthor.rutasegura;

import android.app.job.JobParameters;
import android.app.job.JobService;

/** Consulta periódica de avisos para tutores (respaldo si Firebase no está configurado). */
public class CircleJob extends JobService {
    @Override public boolean onStartJob(JobParameters p) {
        Server.bg(() -> {
            Circle.sync(this);
            jobFinished(p, false);
        });
        return true;
    }

    @Override public boolean onStopJob(JobParameters p) { return true; }
}
