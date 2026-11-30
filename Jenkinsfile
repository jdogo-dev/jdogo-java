// jdogo-java: build, test and (on a release tag, when asked) publish to Maven Central as dev.jdogo.
//
// Jenkins runs in Docker with the host's Docker socket, like the other kernel-gate pipelines: each tool
// runs in its own pinned container against the job's workspace on the host.
//
// Credentials (Jenkins > Credentials):
//   maven-central-token   Username and password: a Central Portal user token (central.sonatype.com)
//   gpg-signing-key       Secret file: the ASCII-armoured private key that signs the artifacts
//   gpg-passphrase        Secret text: that key's passphrase
pipeline {
  agent any

  options {
    disableConcurrentBuilds()
    buildDiscarder(logRotator(numToKeepStr: '20'))
    timeout(time: 60, unit: 'MINUTES')
    timestamps()
  }

  parameters {
    booleanParam(name: 'PUBLISH', defaultValue: false, description: 'On a release tag (vX.Y.Z): sign and publish dev.jdogo:* to Maven Central')
  }

  environment {
    MAVEN_IMAGE = 'maven:3.9.12-eclipse-temurin-17@sha256:a0603aab698040d9c94259f379ec0487da1678560748d6c7508483034033c53d'
    GITLEAKS_IMAGE = 'ghcr.io/gitleaks/gitleaks:v8.30.1@sha256:c00b6bd0aeb3071cbcb79009cb16a60dd9e0a7c60e2be9ab65d25e6bc8abbb7f'
    SHARED_M2_VOLUME = 'jenkins-shared-m2'
  }

  stages {
    stage('Resolve Workspace Mount') {
      steps {
        script {
          env.JENKINS_HOME_SOURCE = sh(
            script: '''docker inspect "$HOSTNAME" --format '{{range .Mounts}}{{if eq .Destination "/var/jenkins_home"}}{{.Source}}{{end}}{{end}}' ''',
            returnStdout: true
          ).trim()
          if (!env.JENKINS_HOME_SOURCE) {
            error 'Could not resolve the host mount backing /var/jenkins_home in the Jenkins container.'
          }
          env.HOST_WORKSPACE = "${env.JENKINS_HOME_SOURCE}/workspace/${env.JOB_NAME}"
        }
      }
    }

    stage('Fetch Spec Fixtures') {
      steps {
        // The jdogo-dev repositories are private. git gets the token from a one-off credential helper,
        // so it is never part of a URL, the git config or the build log.
        withCredentials([usernamePassword(credentialsId: 'github-jdogo-dev', usernameVariable: 'GH_USER', passwordVariable: 'GH_TOKEN')]) {
          sh '''
            git submodule sync --recursive
            git -c credential.helper= -c 'credential.helper=!f() { echo "username=$GH_USER"; echo "password=$GH_TOKEN"; }; f' submodule update --init --recursive
          '''
        }
      }
    }

    stage('Scan Repository for Secrets') {
      steps {
        sh '''
          docker run --rm --user "$(id -u):$(id -g)" -e HOME=/tmp \
            -v "$HOST_WORKSPACE":/repo:ro "$GITLEAKS_IMAGE" \
            dir /repo --config=/repo/.gitleaks.toml --no-banner --no-color --redact
        '''
      }
    }

    stage('Build and Test') {
      steps {
        sh '''
          docker run --rm --user "$(id -u):$(id -g)" -e HOME=/tmp \
            -v "$HOST_WORKSPACE":/workspace -v "$SHARED_M2_VOLUME":/tmp/.m2 \
            --entrypoint /bin/sh "$MAVEN_IMAGE" \
            -c 'cd /workspace && mkdir -p /tmp/.m2/repository && mvn -B -Dmaven.repo.local=/tmp/.m2/repository clean verify'
          java_cli=$(ls jdogo-cli/target/jdogo-cli-*[0-9].jar)
          sha256sum "$java_cli" | tee jdogo-cli/target/SHA256SUMS
        '''
        junit allowEmptyResults: true, testResults: '**/target/surefire-reports/*.xml'
        archiveArtifacts artifacts: 'jdogo-cli/target/jdogo-cli-*.jar,jdogo-cli/target/SHA256SUMS', fingerprint: true
      }
    }

    stage('Publish to Maven Central') {
      when {
        allOf {
          buildingTag()
          expression { params.PUBLISH }
        }
      }
      steps {
        sh '''
          VERSION="${TAG_NAME#v}"
          POM_VERSION=$(sed -n 's:.*<version>\\(.*\\)</version>.*:\\1:p' pom.xml | head -1)
          [ "$POM_VERSION" = "$VERSION" ] || { echo "Tag $TAG_NAME does not match pom.xml version $POM_VERSION"; exit 1; }
        '''
        withCredentials([
          usernamePassword(credentialsId: 'maven-central-token', usernameVariable: 'CENTRAL_USER', passwordVariable: 'CENTRAL_PASS'),
          file(credentialsId: 'gpg-signing-key', variable: 'GPG_KEY_FILE'),
          string(credentialsId: 'gpg-passphrase', variable: 'MAVEN_GPG_PASSPHRASE')
        ]) {
          sh '''
            set +x
            docker run --rm --user "$(id -u):$(id -g)" -e HOME=/tmp \
              -e CENTRAL_USER -e CENTRAL_PASS -e MAVEN_GPG_PASSPHRASE \
              -v "$HOST_WORKSPACE":/workspace -v "$SHARED_M2_VOLUME":/tmp/.m2 \
              -v "$GPG_KEY_FILE":/tmp/signing-key.asc:ro \
              --entrypoint /bin/sh "$MAVEN_IMAGE" -c '
                set -e
                gpg --batch --import /tmp/signing-key.asc
                mkdir -p /tmp/.m2/repository
                printf "<settings><servers><server><id>central</id><username>%s</username><password>%s</password></server></servers></settings>" \
                  "$CENTRAL_USER" "$CENTRAL_PASS" > /tmp/central-settings.xml
                cd /workspace
                mvn -B -s /tmp/central-settings.xml -Dmaven.repo.local=/tmp/.m2/repository -P release -DskipTests deploy'
          '''
        }
      }
    }
  }

  post {
    success { echo "jdogo-java: ${env.TAG_NAME ?: env.BRANCH_NAME ?: 'build'} passed" }
    failure { echo 'jdogo-java: build failed' }
  }
}
